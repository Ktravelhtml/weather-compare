@file:OptIn(ExperimentalMaterial3Api::class)

package app.sorakurabe.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Umbrella
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import app.sorakurabe.data.dirDegrees
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sorakurabe.data.Bundle
import app.sorakurabe.data.HERE_ID
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SystemUpdate
import kotlinx.coroutines.launch
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import app.sorakurabe.data.Municipality
import app.sorakurabe.data.Places
import app.sorakurabe.data.prefName
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.OutlinedTextField
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import app.sorakurabe.data.CITIES
import app.sorakurabe.data.City
import app.sorakurabe.data.Current
import app.sorakurabe.data.DayForecast
import app.sorakurabe.data.HourPoint
import app.sorakurabe.data.Hourly
import app.sorakurabe.data.JST
import app.sorakurabe.data.NewsItem
import app.sorakurabe.data.NewsKind
import app.sorakurabe.data.NewsSource
import app.sorakurabe.data.dateText
import app.sorakurabe.data.Overview
import app.sorakurabe.data.Source
import app.sorakurabe.data.SourceResult
import app.sorakurabe.data.WeekDay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

private const val DOW = "日月火水木金土"
internal fun LocalDate.dow() = DOW[dayOfWeek.value % 7].toString()
private fun LocalDate.md() = "$monthValue/$dayOfMonth"
internal val HHMM = DateTimeFormatter.ofPattern("H:mm")
private fun deg(v: Int?) = v?.let { "$it°" } ?: "—"
internal fun fmt1(v: Double) = if (v == v.roundToInt().toDouble()) v.roundToInt().toString() else "%.1f".format(v)

/* ================================ 画面全体 ================================ */

@Composable
fun App(vm: WeatherViewModel) {
    val st by vm.state.collectAsStateWithLifecycle()
    var picking by rememberSaveable { mutableStateOf(false) }
    var article by remember { mutableStateOf<NewsItem?>(null) }
    var showAiScoreboard by remember { mutableStateOf(false) }
    var disasterTabMode by remember { mutableStateOf(DisasterMapMode.QUAKE) }
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    val snackbar = remember { SnackbarHostState() }
    val ctx = LocalContext.current
    val uiPrefs = remember(ctx) { ctx.getSharedPreferences("sorakurabe_ui", android.content.Context.MODE_PRIVATE) }
    var showOnboarding by remember { mutableStateOf(!uiPrefs.getBoolean("onboarding_done_v1", false)) }
    var menu by remember { mutableStateOf(false) }
    val rainOn by vm.rainOn.collectAsStateWithLifecycle()
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.setRainNotify(true) else vm.showLocError("通知が許可されませんでした")
    }
        // 現在地：権限をもらってから位置を取る
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.useLocation() else vm.showLocError("位置情報の利用が許可されませんでした")
    }
    // 初回起動時はデフォルトで位置情報を求めて現在地の天気を表示
    LaunchedEffect(Unit) {
        if (!uiPrefs.getBoolean("default_loc_requested_v1", false)) {
            uiPrefs.edit().putBoolean("default_loc_requested_v1", true).apply()
            if (vm.hasLocationPermission()) {
                vm.useLocation()
            } else {
                askLocation.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
        }
    }
    LaunchedEffect(st.locError) {
        st.locError?.let { snackbar.showSnackbar(it); vm.clearLocError() }
    }
    val update by app.sorakurabe.update.Updater.state.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var manualCheck by remember { mutableStateOf(false) }
    LaunchedEffect(update, manualCheck) {
        if (!manualCheck) return@LaunchedEffect
        when (val u = update) {
            // 表示は別のコルーチンで（manualCheck を戻すとこの LaunchedEffect は取り消されるため）
            is app.sorakurabe.update.Updater.State.UpToDate -> {
                val msg = "最新のバージョンです（v${app.sorakurabe.update.Updater.currentName(ctx)}）"
                manualCheck = false; app.sorakurabe.update.Updater.dismiss(); scope.launch { snackbar.showSnackbar(msg) }
            }
            is app.sorakurabe.update.Updater.State.Failed -> if (u.release == null) {
                manualCheck = false; app.sorakurabe.update.Updater.dismiss(); scope.launch { snackbar.showSnackbar(u.message) }
            }
            is app.sorakurabe.update.Updater.State.Checking, app.sorakurabe.update.Updater.State.Idle -> {}
            else -> manualCheck = false
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (st.tab != Tab.DISASTER) TopAppBar(
                title = {
                    Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable { picking = true }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (st.isHere) {
                                Icon(Icons.Filled.NearMe, "現在地", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(st.city.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            if (st.locating) "現在地を確認中…" else subtitle(st),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { picking = true }) { Icon(Icons.Outlined.LocationOn, "地域を選ぶ") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "その他") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("雨の通知") },
                                leadingIcon = { Icon(Icons.Outlined.NotificationsActive, null) },
                                trailingIcon = { Switch(checked = rainOn, onCheckedChange = null) },
                                onClick = {
                                    menu = false
                                    if (!rainOn && Build.VERSION.SDK_INT >= 33 &&
                                        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                    ) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    else vm.setRainNotify(!rainOn)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("天気を共有") },
                                leadingIcon = { Icon(Icons.Outlined.Share, null) },
                                onClick = { menu = false; shareWeather(ctx, st) },
                            )
                            DropdownMenuItem(
                                text = { Text("チュートリアルを見る") },
                                leadingIcon = { Icon(Icons.Outlined.HelpOutline, null) },
                                onClick = { menu = false; showOnboarding = true },
                            )
                            DropdownMenuItem(
                                text = { Text("アップデートを確認") },
                                leadingIcon = { Icon(Icons.Outlined.SystemUpdate, null) },
                                trailingIcon = { Text("v${app.sorakurabe.update.Updater.currentName(ctx)}", style = MaterialTheme.typography.labelSmall) },
                                onClick = {
                                    menu = false; manualCheck = true
                                    scope.launch { app.sorakurabe.update.Updater.check(ctx) }
                                },
                            )
                        }
                    }
                    if (st.anyLoading) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    } else {
                        IconButton(onClick = vm::refresh) { Icon(Icons.Outlined.Refresh, "更新") }
                    }
                },
                scrollBehavior = scroll,
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    val selected = st.tab == t
                    NavigationBarItem(
                        selected = selected,
                        onClick = { vm.selectTab(t) },
                        icon = { Icon(t.icon(selected), null) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { pad ->
        if (st.tab == Tab.DISASTER) {
            Column(Modifier.fillMaxSize()) {
                UpdateBanner(update)
                DisasterTab(
                    st = st,
                    mode = disasterTabMode,
                    onModeChange = { disasterTabMode = it },
                    onRetry = { vm.loadDisaster(force = true) },
                    bottomInset = pad.calculateBottomPadding(),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        } else {
            Column(Modifier.padding(pad).fillMaxSize()) {
                UpdateBanner(update)
                PullToRefreshBox(
                    isRefreshing = st.anyLoading && (when (st.tab) {
                        Tab.NEWS -> st.news.data != null
                        Tab.AI -> st.aiBriefing != null
                        else -> st.primary?.data != null
                    }),
                    onRefresh = vm::refresh,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    when (st.tab) {
                        Tab.NEWS -> NewsTab(
                            st = st,
                            onOpenArticle = { article = it },
                            onOpenDisasterMap = { mode ->
                                disasterTabMode = mode
                                vm.selectTab(Tab.DISASTER)
                            },
                            onRetry = { vm.loadNews(force = true); vm.loadDisaster(force = true) },
                        )
                        Tab.AI -> SoraAITab(
                            st = st,
                            onRefreshBriefing = { vm.loadAIBriefing(force = true) },
                            onAsk = vm::askSoraAI,
                        )
                        else -> {
                            val cur = st.primary
                            when {
                                cur == null -> Loading()
                                cur.data == null && cur.error != null -> CenterMessage(
                                    if (st.tab == Tab.RADAR) "雨雲レーダーを取得できませんでした" else "天気データを取得できませんでした",
                                    cur.error, vm::refresh,
                                )
                                cur.data == null -> Loading()
                                st.tab == Tab.TODAY -> TodayTab(
                                    st = st,
                                    onRetry = vm::refresh,
                                    onSeg = vm::selectSeg,
                                    onOpenRadar = { vm.selectTab(Tab.RADAR) },
                                    onOpenDisaster = { mode ->
                                        disasterTabMode = mode
                                        vm.selectTab(Tab.DISASTER)
                                    },
                                    onOpenAiScoreboard = { showAiScoreboard = true },
                                )
                                else -> st.radar.data?.let { RadarTab(it, st.city, st.env.data?.radarLayers) } ?: Loading()
                            }
                        }
                    }
                }
            }
        }
    }

    article?.let { item ->
        NewsArticleDialog(item = item, onClose = { article = null })
    }

    if (showAiScoreboard) {
        st.aiMeta?.let { meta ->
            AiScoreboardSheet(meta = meta, onDismiss = { showAiScoreboard = false })
        } ?: run { showAiScoreboard = false }
    }

    if (showOnboarding) {
        OnboardingDialog(
            onFinish = {
                uiPrefs.edit().putBoolean("onboarding_done_v1", true).apply()
                showOnboarding = false
            },
        )
    }

    if (picking) CitySheet(
        st, vm::municipalities,
        onDismiss = { picking = false },
        onSelect = { id ->
            picking = false
            if (id == HERE_ID && !vm.hasLocationPermission()) askLocation.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
            else vm.selectCity(id)
        },
        onAdd = { vm.addPlace(it); picking = false },
        onRemove = vm::removePlace,
    )
}

/** 今の天気を文章にして共有 */
private fun shareWeather(ctx: android.content.Context, st: UiState) {
    val ok = Source.entries.associateWith { (st.overview.data?.results?.get(it) as? SourceResult.Ok)?.data }
    val now = listOfNotNull(ok[Source.TENKI]?.current, ok[Source.WEATHERNEWS]?.current).firstOrNull { it.temp != null }
    val lines = mutableListOf("${st.city.name}の天気（ソラクラベ）")
    now?.temp?.let { lines += "現在 ${fmt1(it)}°" }
    Source.entries.forEach { s ->
        ok[s]?.days?.firstOrNull()?.let { d ->
            val pop = d.precip.filterNotNull().maxOrNull()
            lines += "${s.label}：${d.weather} ${deg(d.high)}/${deg(d.low)}" + (pop?.let { " 降水${it}%" } ?: "")
        }
    }
    val text = lines.joinToString("\n")
    ctx.startActivity(android.content.Intent.createChooser(
        android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text),
        "天気を共有",
    ))
}

private fun Tab.icon(selected: Boolean) = when (this) {
    Tab.TODAY -> if (selected) Icons.Filled.WbSunny else Icons.Outlined.WbSunny
    Tab.RADAR -> if (selected) Icons.Filled.Radar else Icons.Outlined.Radar
    Tab.DISASTER -> if (selected) Icons.Filled.Shield else Icons.Outlined.Shield
    Tab.NEWS -> if (selected) Icons.Filled.Newspaper else Icons.Outlined.Newspaper
    Tab.AI -> if (selected) Icons.Filled.AutoAwesome else Icons.Outlined.AutoAwesome
}

private fun subtitle(st: UiState): String {
    if (st.tab == Tab.DISASTER) {
        val fetched = st.disaster.data?.fetchedAt ?: return if (st.disaster.loading) "読み込み中…" else "気象庁 地震・警報マップ"
        return "気象庁 防災情報 · ${Instant.ofEpochMilli(fetched).atZone(JST).format(HHMM)} 更新"
    }
    if (st.tab == Tab.AI) {
        return "ソラAI · ${st.city.name}の4社比較アドバイス"
    }
    if (st.tab == Tab.NEWS) {
        val fetched = st.news.data?.fetchedAt ?: return if (st.news.loading) "読み込み中…" else "気象ニュース・防災"
        return "${Instant.ofEpochMilli(fetched).atZone(JST).format(HHMM)} 更新"
    }
    if (st.tab == Tab.RADAR) {
        val n = st.radar.data ?: return if (st.radar.loading) "読み込み中…" else "ソラクラベ"
        return "気象庁 ナウキャスト · ${n.frames[n.nowIndex].time.format(HHMM)} 観測"
    }
    val cur = st.primary ?: return "ソラクラベ"
    val data = (cur.data as? Bundle<*>) ?: return if (cur.loading) "読み込み中…" else "ソラクラベ"
    val t = Instant.ofEpochMilli(data.fetchedAt).atZone(JST).format(HHMM)
    return "ソラクラベ · ${t} 取得" + if (data.cached) "（キャッシュ）" else ""
}

@Composable
private fun CitySheet(
    st: UiState,
    table: () -> Map<String, Municipality>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onAdd: (Municipality) -> Unit,
    onRemove: (String) -> Unit,
) {
    val city = st.city
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(query) { Places.search(table(), query) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("地域", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            placeholder = { Text("市区町村名で検索（例：尼崎、札幌 中央）") },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = {
                if (st.adding) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "消す") }
            },
            singleLine = true, shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            if (query.isNotBlank()) {
                if (results.isEmpty()) item {
                    Text("見つかりませんでした", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
                }
                items(results, key = { it.code }) { m ->
                    ListItem(
                        headlineContent = { Text(m.name) },
                        supportingContent = { Text(m.prefName()) },
                        trailingContent = { Icon(Icons.Outlined.Add, "登録して表示") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(16.dp)).clickable(enabled = !st.adding) { onAdd(m) },
                    )
                }
                return@LazyColumn
            }
            item {
                ListItem(
                    headlineContent = { Text("現在地") },
                    supportingContent = { Text(if (city.id == HERE_ID) city.name else "位置情報から市区町村を判定") },
                    leadingContent = { RadioButton(selected = city.id == HERE_ID, onClick = { onSelect(HERE_ID) }) },
                    trailingContent = { Icon(Icons.Filled.MyLocation, null, tint = MaterialTheme.colorScheme.primary) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(16.dp)).clickable { onSelect(HERE_ID) },
                )
            }
            if (st.places.isNotEmpty()) {
                item { SheetHeader("登録地点") }
                items(st.places, key = { it.id }) { c ->
                    ListItem(
                        headlineContent = { Text(c.name) },
                        leadingContent = { RadioButton(selected = c.id == city.id, onClick = { onSelect(c.id) }) },
                        trailingContent = { IconButton(onClick = { onRemove(c.id) }) { Icon(Icons.Outlined.Close, "登録を外す") } },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(16.dp)).clickable { onSelect(c.id) },
                    )
                }
            }
            item { SheetHeader("主な都市") }
            items(CITIES) { c ->
                ListItem(
                    headlineContent = { Text(c.name) },
                    leadingContent = { RadioButton(selected = c.id == city.id, onClick = { onSelect(c.id) }) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(16.dp)).clickable { onSelect(c.id) },
                )
            }
        }
    }
}

@Composable
private fun SheetHeader(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun CenterMessage(title: String, detail: String?, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        TextButton(onClick = onRetry) { Text("再試行") }
    }
}

@Composable
internal fun SectionTitle(text: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.Bottom) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        trailing?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun SourceMark(s: Source, size: Dp = 10.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(LocalWx.current.source(s)))
}

@Composable
private fun SourceError(error: String, onRetry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(6.dp))
        Text("取得できませんでした（$error）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = onRetry) { Text("再試行") }
    }
}

/* ================================ 天気（トップ） ================================ */

@Composable
private fun TodayTab(
    st: UiState,
    onRetry: () -> Unit,
    onSeg: (Seg) -> Unit,
    onOpenRadar: () -> Unit,
    onOpenDisaster: (DisasterMapMode) -> Unit,
    onOpenAiScoreboard: () -> Unit,
) {
    val results = st.overview.data?.results.orEmpty()
    val ok = Source.entries.associateWith { (results[it] as? SourceResult.Ok)?.data }
    val uri = LocalUriHandler.current

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        st.extras.data?.let { ex ->
            item {
                if (!ex.alerts.isNullOrEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AlertStrip(ex.alerts, ex.alertArea, ex.alertCode)
                        if (st.disaster.data != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                    onOpenDisaster(DisasterMapMode.WARNING)
                                },
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "全国の警報・地震マップを見る",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text("地図 〉", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(enabled = st.disaster.data != null) {
                                onOpenDisaster(DisasterMapMode.WARNING)
                            },
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF16A34A),
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                "${st.city.name}：発表中の警報・注意報なし",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            if (st.disaster.data != null) {
                                Text(
                                    "全国マップ 〉",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }
        item { NowCard(ok, st.aiMeta, onOpenAiScoreboard) }
        // 今の天気のすぐ下に各社の比較カード（5分 / 1時間 / 今日明日 / 週間）
        item {
            ElevatedCard {
                SegTabs(st.seg, onSeg)
                val f = st.stateOf(st.seg.feed)
                when {
                    f.data == null && f.error != null -> Box(Modifier.padding(16.dp)) { SourceError(f.error, onRetry) }
                    f.data == null -> Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    else -> when (st.seg) {
                        Seg.FIVE -> st.radar.data?.let { FiveMinContent(it, onOpenRadar) } ?: Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        Seg.HOURLY -> st.hourly.data?.let { HourlyContent(it.results, onRetry) } ?: Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        Seg.DAYS -> DaysContent(results, ok, st.aiMeta, onRetry, onOpenAiScoreboard)
                        Seg.WEEK -> st.weekly.data?.let { WeeklyContent(it.results, onRetry) } ?: Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                }
            }
        }
        // 各社比較の下に傘判定
        st.hourly.data?.let { h -> item { UmbrellaCard(h.results) } }
        st.consensusReport?.let { rep -> item { ConsensusCard(rep) } }
        st.hourly.data?.let { h ->
            item { LaundryCard(h.results, st.city, ok.values.firstNotNullOfOrNull { it?.current?.humidity }) }
        }
        st.clothingAdvice?.let { adv ->
            item { ComfortAndClothingCard(adv, st.pressure.data?.maxUVToday) }
        }
        st.pressure.data?.let { p ->
            item { PressureChartCard(p) }
        }
        st.env.data?.let { env ->
            val curObs = ok[Source.TENKI]?.current?.takeIf { it.temp != null } ?: ok[Source.WEATHERNEWS]?.current
            val nowWx = ok[Source.WEATHERNEWS]?.current?.weather ?: ok[Source.TENKI]?.current?.weather
            env.air?.let { air ->
                item { AirAndSkyDashboardCard(air, curObs?.temp, curObs?.humidity, nowWx) }
            }
            item { WeatherChartAndTyphoonCard(env) }
        }
        item {
            val cur = ok[Source.TENKI]?.current?.takeIf { it.temp != null } ?: ok[Source.WEATHERNEWS]?.current
            val hrFirst = (st.hourly.data?.results?.get(Source.WEATHERNEWS) as? SourceResult.Ok)?.data?.points?.firstOrNull()
                ?: (st.hourly.data?.results?.get(Source.TENKI) as? SourceResult.Ok)?.data?.points?.firstOrNull()
            WeatherMetricsGrid(
                humidity = cur?.humidity ?: ok[Source.WEATHERNEWS]?.current?.humidity,
                temp = cur?.temp,
                wind = cur?.wind ?: hrFirst?.wind,
                windDir = hrFirst?.windDir,
                hpa = st.pressure.data?.currentHpa ?: cur?.pressure,
                pressureRiskLabel = st.pressure.data?.risk?.label,
                maxUv = st.pressure.data?.maxUVToday,
                feelsLike = st.clothingAdvice?.feelsLike,
                clothingTitle = st.clothingAdvice?.title,
            )
        }
        st.extras.data?.let { ex ->
            item { SunCard(ex.sun) }
            if (ex.indexes.isNotEmpty()) {
                item { SectionTitle("生活指数", "tenki.jp") }
                item { LifeIndexRow(ex.indexes) { uri.openUri("https://tenki.jp/indexes/") } }
            }
            ex.overviewText?.let { t -> item { OverviewTextCard(t, ex.overviewOffice) } }
        }
        item { SectionTitle("現在の観測") }
        item {
            ElevatedCard {
                val activeDaySources = app.sorakurabe.data.ACTIVE_SOURCES.filter { s ->
            val r = results[s]
            !(s == Source.SORAKURABE_AI && r is SourceResult.Failed && r.error == "DISABLED")
        }
        activeDaySources.forEachIndexed { k, s ->
                    if (k > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    ObservationRow(s, ok[s]?.current, results[s] is SourceResult.Failed)
                }
            }
        }
        st.disaster.data?.let { dis ->
            item { DisasterSummaryCard(dis, onOpenDisasterMap = onOpenDisaster) }
        }
        item { SectionTitle("出典") }
        item {
            val urlOf: (Source) -> String = when (st.seg) {
                Seg.HOURLY -> st.city::hourlyUrl
                Seg.WEEK -> st.city::weeklyUrl
                else -> st.city::overviewUrl
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Source.entries.forEach { s ->
                    ListItem(
                        headlineContent = { Text(s.label) },
                        supportingContent = { ok[s]?.location?.let { Text(it) } },
                        leadingContent = { SourceMark(s, 12.dp) },
                        trailingContent = {
                            if (s == Source.SORAKURABE_AI) {
                                Text("成績表 〉", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            } else {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, "元のページを開く")
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable {
                            if (s == Source.SORAKURABE_AI && st.aiMeta != null) onOpenAiScoreboard()
                            else uri.openUri(urlOf(s))
                        },
                    )
                }
            }
        }
    }
}

/** 今の天気（コンパクト）。現在の観測と今日の最高・最低の幅、4社サマリー */
@Composable
private fun NowCard(
    ok: Map<Source, Overview?>,
    aiMeta: app.sorakurabe.data.AiFullPayload?,
    onOpenAiScoreboard: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val wx = LocalWx.current
    val now = listOfNotNull(ok[Source.TENKI]?.current, ok[Source.WEATHERNEWS]?.current, ok[Source.SORAKURABE_AI]?.current).firstOrNull { it.temp != null }
    val nowWeather = listOfNotNull(ok[Source.WEATHERNEWS]?.current?.weather, ok[Source.TENKI]?.current?.weather, ok[Source.SORAKURABE_AI]?.current?.weather).firstOrNull()
    val todays = ok.values.mapNotNull { it?.days?.firstOrNull() }
    val highs = todays.mapNotNull { it.high }
    val lows = todays.mapNotNull { it.low }
    val spread = if (highs.size >= 2) highs.max() - highs.min() else 0
    // 前日差は tenki.jp だけが出している
    val tenkiToday = ok[Source.TENKI]?.days?.firstOrNull()
    val tempDiff = ok[Source.TENKI]?.current?.tempDiff

    Card(
        colors = CardDefaults.cardColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer),
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WeatherIcon(nowWeather ?: todays.firstOrNull()?.weather, 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        now?.temp?.let { "${fmt1(it)}°" } ?: "—",
                        style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Normal),
                    )
                    Text(
                        listOfNotNull(
                            now?.humidity?.let { "湿度 ${it.roundToInt()}%" },
                            now?.wind?.let { "風 ${fmt1(it)}m/s" },
                            tempDiff?.let { "昨日より ${signed1(it)}°" },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(rangeText(highs), style = MaterialTheme.typography.titleLarge, color = wx.high, fontWeight = FontWeight.SemiBold)
                    Text(rangeText(lows), style = MaterialTheme.typography.titleLarge, color = wx.low, fontWeight = FontWeight.SemiBold)
                    if (tenkiToday?.highDiff != null || tenkiToday?.lowDiff != null) {
                        Text(
                            "前日比 ${tenkiToday.highDiff?.let { signed(it) } ?: "—"} / ${tenkiToday.lowDiff?.let { signed(it) } ?: "—"}",
                            style = MaterialTheme.typography.labelSmall, color = cs.onPrimaryContainer.copy(alpha = 0.75f),
                        )
                    }
                }
            }
            if (highs.size >= 2) {
                Spacer(Modifier.height(10.dp))
                val warn = spread >= 3
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (warn) Icons.Outlined.WarningAmber else Icons.Outlined.CheckCircle, null, Modifier.size(16.dp),
                        tint = if (warn) cs.tertiary else cs.onPrimaryContainer.copy(alpha = 0.7f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (warn) "今日の最高気温は予報が割れています（差 ${spread}°）" else "今日の予報は${highs.size}社でほぼ一致（差 ${spread}°）",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (warn) cs.tertiary else cs.onPrimaryContainer.copy(alpha = 0.8f),
                        modifier = Modifier.weight(1f),
                    )
                    if (aiMeta != null) {
                        val aiColor = wx.source(Source.SORAKURABE_AI)
                        Surface(
                            color = aiColor.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(99.dp),
                            modifier = Modifier.clip(RoundedCornerShape(99.dp)).clickable { onOpenAiScoreboard() },
                        ) {
                            Text(
                                "AI成績表 〉",
                                Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = aiColor,
                            )
                        }
                    }
                }
            }
            // 4社の今日の一覧ミニ比較バー
            if (todays.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = cs.onPrimaryContainer.copy(alpha = 0.14f))
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val visibleSources = app.sorakurabe.data.ACTIVE_SOURCES.filter { it != Source.SORAKURABE_AI || ok[it] != null }
                    visibleSources.forEach { s ->
                        val d = ok[s]?.days?.firstOrNull()
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .let { m -> if (s == Source.SORAKURABE_AI && aiMeta != null) m.clickable { onOpenAiScoreboard() } else m }
                                .padding(vertical = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SourceMark(s, 6.dp)
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    s.short,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = if (s == Source.SORAKURABE_AI) androidx.compose.ui.unit.TextUnit(9.5f, androidx.compose.ui.unit.TextUnitType.Sp) else MaterialTheme.typography.labelSmall.fontSize
                                    ),
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            if (d != null) {
                                WeatherIcon(d.weather, 20.dp)
                                Text(
                                    "${deg(d.high)}/${deg(d.low)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            } else {
                                Text("—", style = MaterialTheme.typography.labelSmall, color = cs.onPrimaryContainer.copy(alpha = 0.5f))
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun signed(v: Int) = if (v > 0) "+$v" else if (v < 0) "−${-v}" else "±0"
internal fun signed1(v: Double) = if (v > 0) "+${fmt1(v)}" else if (v < 0) "−${fmt1(-v)}" else "±0"

private fun rangeText(v: List<Int>) = when {
    v.isEmpty() -> "—"
    v.min() == v.max() -> "${v.min()}°"
    else -> "${v.min()}–${v.max()}°"
}

/** カード上部の切り替え。選んだものだけ塗りつぶす */
@Composable
private fun SegTabs(seg: Seg, onSeg: (Seg) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(10.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHighest).padding(3.dp),
    ) {
        Seg.entries.forEach { s ->
            val sel = s == seg
            Box(
                Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(11.dp))
                    .background(if (sel) cs.primary else Color.Transparent)
                    .clickable { onSeg(s) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    s.label, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    color = if (sel) cs.onPrimary else cs.onSurfaceVariant,
                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}

/* ---------------- 5分ごと ---------------- */

@Composable
private fun FiveMinContent(n: app.sorakurabe.data.Nowcast, onOpenRadar: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val (title, detail, rainy) = nowcastHeadline(n)
    var selected by rememberSaveable(n.fetchedAt) { mutableStateOf(n.nowIndex) }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (rainy) Icons.Outlined.Umbrella else Icons.Outlined.CheckCircle, null, tint = if (rainy) wxRain() else cs.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        TextButton(onClick = onOpenRadar) { Text("レーダー") }
    }
    RainChart(n.points, n.nowIndex, selected) { selected = it }
    Legend(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp))
}

@Composable
private fun wxRain() = LocalWx.current.rain

/* ---------------- 今日明日 ---------------- */

@Composable
private fun DaysContent(
    results: Map<Source, SourceResult<Overview>>,
    ok: Map<Source, Overview?>,
    aiMeta: app.sorakurabe.data.AiFullPayload?,
    onRetry: () -> Unit,
    onOpenAiScoreboard: () -> Unit,
) {
    for (i in 0..1) {
        val day = ok.values.firstNotNullOfOrNull { it?.days?.getOrNull(i) }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = if (i == 0) 0.dp else 8.dp), verticalAlignment = Alignment.Bottom) {
            Text(if (i == 0) "今日" else "明日", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(6.dp))
            day?.date?.let { Text("${it.md()}（${it.dow()}）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        val activeDaySources = app.sorakurabe.data.ACTIVE_SOURCES.filter { s ->
            val r = results[s]
            !(s == Source.SORAKURABE_AI && r is SourceResult.Failed && r.error == "DISABLED")
        }
        activeDaySources.forEachIndexed { k, s ->
            if (k > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
            val r = results[s]
            if (r is SourceResult.Failed) {
                SourceHeaderRow(s) { SourceError(r.error, onRetry) }
            } else {
                ok[s]?.days?.getOrNull(i)?.let { ForecastRow(s, it, if (s == Source.SORAKURABE_AI) aiMeta else null, onOpenAiScoreboard) }
                    ?: SourceHeaderRow(s) { Text("データなし", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun SourceHeaderRow(s: Source, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        SourceBar(s)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.label, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
private fun SourceBar(s: Source, height: Dp = 40.dp) {
    Box(Modifier.width(4.dp).height(height).clip(RoundedCornerShape(2.dp)).background(LocalWx.current.source(s)))
}

@Composable
private fun ForecastRow(
    s: Source,
    d: DayForecast,
    aiMeta: app.sorakurabe.data.AiFullPayload? = null,
    onOpenAiScoreboard: () -> Unit = {},
) {
    val wx = LocalWx.current
    val rowMod = if (s == Source.SORAKURABE_AI && aiMeta != null) {
        Modifier.fillMaxWidth().clickable { onOpenAiScoreboard() }.padding(horizontal = 16.dp, vertical = 10.dp)
    } else {
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
    }
    Row(rowMod, verticalAlignment = Alignment.CenterVertically) {
        SourceBar(s, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(s.label, style = MaterialTheme.typography.titleSmall)
                if (s == Source.SORAKURABE_AI && aiMeta != null) {
                    val aiColor = wx.source(s)
                    Surface(color = aiColor.copy(alpha = 0.14f), shape = RoundedCornerShape(99.dp)) {
                        val errPrefix = aiMeta.predTmaxErr?.let { "±${fmt1(it)}° · " } ?: ""
                        Text(
                            "${errPrefix}根拠 〉",
                            Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = aiColor,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            PrecipStrip(d)
        }
        Spacer(Modifier.width(12.dp))
        WeatherIcon(d.weather, 34.dp)
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.widthIn(min = 40.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                d.highDiff?.let { DiffTag(it) }
                Text(deg(d.high), style = MaterialTheme.typography.titleLarge, color = if (d.high == null) MaterialTheme.colorScheme.onSurfaceVariant else wx.high)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                d.lowDiff?.let { DiffTag(it) }
                Text(deg(d.low), style = MaterialTheme.typography.titleMedium, color = if (d.low == null) MaterialTheme.colorScheme.onSurfaceVariant else wx.low)
            }
        }
    }
}

/** 前日差の小さな表示（[+1] など） */
@Composable
private fun DiffTag(v: Int) {
    Text(
        "[${signed(v)}]", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(end = 4.dp, bottom = 3.dp),
    )
}

private fun shortLabel(l: String) = when (l) {
    "00-06" -> "0時"; "06-12" -> "6時"; "12-18" -> "12時"; "18-24" -> "18時"; else -> l
}

/** 降水確率（時間帯ごと）を小さな棒で並べる。null は「—」、0 は 0% */
@Composable
private fun PrecipStrip(d: DayForecast) {
    val cs = MaterialTheme.colorScheme
    val wx = LocalWx.current
    if (d.precip.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        d.precip.forEachIndexed { i, v ->
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(shortLabel(d.precipLabels.getOrElse(i) { "" }), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 1)
                    Text(v?.let { "$it%" } ?: "—", style = MaterialTheme.typography.labelMedium, color = if (v == null) cs.onSurfaceVariant else cs.onSurface, maxLines = 1)
                }
                Spacer(Modifier.height(3.dp))
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(cs.surfaceContainerHighest)) {
                    if (v != null && v > 0) {
                        Box(Modifier.fillMaxWidth(v.coerceIn(0, 100) / 100f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(wx.rain))
                    }
                }
            }
        }
    }
}

@Composable
private fun NewsCard(st: NewsState, onRetry: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val uri = LocalUriHandler.current
    val fetchedLabel = st.data?.fetchedAt?.let {
        Instant.ofEpochMilli(it).atZone(JST).format(HHMM) + " 更新"
    }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("気象ニュース", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                if (fetchedLabel != null) {
                    Text(fetchedLabel, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
            }

            when {
                st.data == null && st.loading -> {
                    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    }
                }
                st.data == null && st.error != null -> {
                    SourceError(st.error, onRetry)
                }
                st.data != null -> {
                    st.data.sources.forEachIndexed { idx, src ->
                        if (idx > 0) HorizontalDivider(color = cs.outlineVariant)
                        NewsSourceSection(src, onRetry = onRetry, onOpenUrl = { url -> uri.openUri(url) })
                    }
                }
            }
        }
    }
}

@Composable
private fun NewsSourceSection(src: NewsSource, onRetry: () -> Unit, onOpenUrl: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val wx = LocalWx.current
    val dotColor = if (src.key == "weathernews") wx.source(Source.WEATHERNEWS) else wx.source(Source.TENKI)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
            Text(src.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
        if (!src.ok) {
            SourceError(src.error ?: "取得できませんでした", onRetry)
        } else {
            src.items.take(6).forEachIndexed { i, item ->
                if (i > 0) HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                val (badgeBg, badgeFg) = when (item.kind) {
                    NewsKind.NEWS -> cs.primary.copy(alpha = 0.14f) to cs.primary
                    NewsKind.FORECASTER -> cs.tertiary.copy(alpha = 0.16f) to cs.tertiary
                    NewsKind.COLUMN -> cs.secondary.copy(alpha = 0.16f) to cs.secondary
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenUrl(item.url) }
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(color = badgeBg, shape = RoundedCornerShape(99.dp)) {
                            Text(
                                item.kind.label,
                                Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = badgeFg,
                            )
                        }
                        Text(
                            item.dateText() ?: "—",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                        item.category?.let { cat ->
                            Text(
                                cat,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ObservationRow(s: Source, c: Current?, failed: Boolean) {
    ListItem(
        leadingContent = { SourceMark(s) },
        headlineContent = {
            Text(
                if (c?.temp != null) "${fmt1(c.temp)}°" else s.label,
                style = MaterialTheme.typography.titleMedium,
            )
        },
        overlineContent = { if (c?.temp != null) Text(s.label) },
        supportingContent = {
            val line = when {
                failed -> "取得できませんでした"
                c?.temp == null -> "観測値の公開なし"
                else -> listOfNotNull(
                    c.humidity?.let { "湿度 ${it.roundToInt()}%" },
                    c.pressure?.let { "${fmt1(it)} hPa" },
                    c.wind?.let { "風 ${fmt1(it)} m/s" },
                ).joinToString(" · ")
            }
            Text(line)
        },
        trailingContent = { if (c?.temp != null) WeatherIcon(c.weather, 26.dp) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/* ---------------- 1時間ごと ---------------- */

private val COL_W = 48.dp
private val LABEL_W = 84.dp
private val CHART_H = 104.dp
private val ROW_H = 22.dp
private val ICON_ROW_H = 36.dp
private val SRC_H = 26.dp

/** ウェザーニュースのアプリ風の表。サイトごとに 天気・降水・気温・風速（・確率）、いちばん下に気温グラフ */
@Composable
private fun HourlyContent(results: Map<Source, SourceResult<Hourly>>, onRetry: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val wx = LocalWx.current
    val now = LocalDateTime.now(JST).truncatedTo(ChronoUnit.HOURS)
    val end = now.plusHours(48)

    val bySource: Map<Source, Map<LocalDateTime, HourPoint>> = Source.entries.associateWith { s ->
        (results[s] as? SourceResult.Ok)?.data?.points.orEmpty()
            .filter { !it.time.isBefore(now) && it.time.isBefore(end) }.associateBy { it.time }
    }
    val times = bySource.values.flatMap { it.keys }.distinct().sorted()
    val temps = bySource.values.flatMap { m -> m.values.mapNotNull { it.temp } }
    val tMin = (temps.minOrNull() ?: 0.0).let { kotlin.math.floor(it) - 1 }
    val tMax = (temps.maxOrNull() ?: 1.0).let { kotlin.math.ceil(it) + 1 }
    val hScroll = rememberScrollState()
    val rows = { s: Source -> if (s == Source.WEATHERNEWS) 3 else 5 } // 降水・気温・（確率・湿度・）風

    Row(Modifier.padding(bottom = 10.dp)) {
        val activeHrSources = app.sorakurabe.data.ACTIVE_SOURCES.filter { s ->
            val r = results[s]
            !(s == Source.SORAKURABE_AI && r is SourceResult.Failed && r.error == "DISABLED")
        }
        // 左の固定列（見出し）
        Column(Modifier.width(LABEL_W).padding(start = 12.dp)) {
            HeadLabel("日", 20.dp); HeadLabel("時", 26.dp)
            activeHrSources.forEach { s ->
                Row(Modifier.height(SRC_H), verticalAlignment = Alignment.CenterVertically) {
                    SourceMark(s, 7.dp); Spacer(Modifier.width(4.dp))
                    Text(
                        s.short,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (results[s] is SourceResult.Failed) {
                    Spacer(Modifier.height(ICON_ROW_H + ROW_H * rows(s)))
                } else {
                    HeadLabel("天気", ICON_ROW_H)
                    HeadLabel("降水", ROW_H); HeadLabel("気温", ROW_H)
                    if (s != Source.WEATHERNEWS) { HeadLabel("確率", ROW_H); HeadLabel("湿度", ROW_H) }
                    HeadLabel("風", ROW_H)
                }
            }
            Spacer(Modifier.height(6.dp))
            Box(Modifier.height(CHART_H).fillMaxWidth()) {
                Text("${tMax.roundToInt()}°", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.align(Alignment.TopStart))
                Text("気温", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterStart))
                Text("${tMin.roundToInt()}°", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.align(Alignment.BottomStart))
            }
        }
        // 横スクロールする時間軸（3サイト共通）
        Column(Modifier.horizontalScroll(hScroll).padding(end = 8.dp)) {
            // 横スクロール連動のスティッキー日付行（ウェザーニュースのように左端に追従し、次の日付が来たら押し出す）
            val density = LocalDensity.current
            val colWPx = with(density) { COL_W.toPx() }
            val dateLabelWPx = with(density) { 52.dp.toPx() }
            val daySpans = remember(times) {
                buildList {
                    var idx = 0
                    while (idx < times.size) {
                        val d = times[idx].toLocalDate()
                        var endIdx = idx + 1
                        while (endIdx < times.size && times[endIdx].toLocalDate() == d) endIdx++
                        add(Triple(d, idx, endIdx))
                        idx = endIdx
                    }
                }
            }
            Box(Modifier.width(COL_W * times.size).height(20.dp)) {
                daySpans.forEach { (d, startIdx, endIdx) ->
                    val startPx = startIdx * colWPx
                    val maxPx = (endIdx * colWPx - dateLabelWPx).coerceAtLeast(startPx)
                    Box(
                        Modifier
                            .offset {
                                val x = hScroll.value.toFloat().coerceIn(startPx, maxPx).roundToInt()
                                IntOffset(x, 0)
                            }
                            .width(52.dp)
                            .height(20.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            "${d.dayOfMonth}(${d.dow()})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            Row(Modifier.height(26.dp)) {
                times.forEachIndexed { i, t ->
                    Box(Modifier.width(COL_W), contentAlignment = Alignment.Center) {
                        Text(
                            "${t.hour}", style = MaterialTheme.typography.titleSmall,
                            color = if (i == 0) cs.primary else cs.onSurface, fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            activeHrSources.forEach { s ->
                val pts = bySource[s].orEmpty()
                // サイト名の帯（色の細線）
                Box(Modifier.height(SRC_H).width(COL_W * times.size), contentAlignment = Alignment.CenterStart) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(wx.source(s).copy(alpha = 0.35f)))
                }
                val r = results[s]
                if (r is SourceResult.Failed) {
                    Box(Modifier.height(ICON_ROW_H + ROW_H * rows(s)).width(COL_W * times.size.coerceAtLeast(6)), contentAlignment = Alignment.CenterStart) {
                        SourceError(r.error, onRetry)
                    }
                    return@forEach
                }
                Row(Modifier.height(ICON_ROW_H)) {
                    times.forEach { t ->
                        Box(Modifier.width(COL_W), contentAlignment = Alignment.Center) { pts[t]?.let { WeatherIcon(it.weather, 30.dp) } }
                    }
                }
                Row(Modifier.height(ROW_H)) { times.forEach { t -> RainCell(pts[t]) } }
                ValueRow(times) { t ->
                    pts[t]?.temp?.let { Text("${it.roundToInt()}°", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
                }
                if (s != Source.WEATHERNEWS) ValueRow(times) { t ->
                    if (pts[t] != null) {
                        val p = pts[t]?.pop
                        Text(p?.let { "$it%" } ?: "—", style = MaterialTheme.typography.labelMedium, color = if ((p ?: 0) >= 50) wx.rain else cs.onSurfaceVariant)
                    }
                }
                if (s != Source.WEATHERNEWS) ValueRow(times) { t ->
                    pts[t]?.humidity?.let { Text("$it%", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant) }
                }
                // 風は向きの矢印（風が吹いていく向き）と風速の数字だけ
                ValueRow(times) { t -> pts[t]?.let { WindCell(it) } }
            }
            Spacer(Modifier.height(6.dp))
            TempChart(times, bySource, tMin, tMax)
        }
    }
    Text(
        "降水は1時間の雨量（mm）、風は m/s（矢印は風が吹いていく向き）。AI行は世界4モデルをアメダス実測で学習補正したソラクラベAIの予報です。ウェザーニュースは降水確率・湿度を公開していません。",
        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
    )
}

/** 風向きの矢印＋風速。10m/s 以上は赤 */
@Composable
private fun WindCell(p: HourPoint) {
    val cs = MaterialTheme.colorScheme
    val speed = p.wind ?: return
    val color = if (speed >= 10) cs.error else cs.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        dirDegrees(p.windDir)?.let { deg -> WindArrow(deg, color, 11.dp); Spacer(Modifier.width(2.dp)) }
        Text(fmt1(speed), style = MaterialTheme.typography.labelMedium, color = color)
    }
}

/** 風が吹いてくる向き [fromDeg]（北 = 0°）を受け取り、吹いていく向きを指す矢印を描く */
@Composable
internal fun WindArrow(fromDeg: Float, color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        rotate(fromDeg + 180f) {
            val w = this.size.width; val h = this.size.height
            val path = Path().apply {
                moveTo(w / 2, 0f); lineTo(w * 0.92f, h * 0.62f); lineTo(w * 0.6f, h * 0.55f)
                lineTo(w * 0.6f, h); lineTo(w * 0.4f, h); lineTo(w * 0.4f, h * 0.55f); lineTo(w * 0.08f, h * 0.62f); close()
            }
            drawPath(path, color)
        }
    }
}

@Composable
private fun HeadLabel(text: String, h: Dp) {
    Box(Modifier.height(h), contentAlignment = Alignment.CenterStart) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ValueRow(times: List<LocalDateTime>, cell: @Composable (LocalDateTime) -> Unit) {
    Row(Modifier.height(ROW_H)) {
        times.forEach { t -> Box(Modifier.width(COL_W), contentAlignment = Alignment.Center) { cell(t) } }
    }
}

@Composable
private fun RainCell(p: HourPoint?) {
    val cs = MaterialTheme.colorScheme
    val wx = LocalWx.current
    Box(Modifier.width(COL_W).height(ROW_H).padding(horizontal = 4.dp, vertical = 1.dp), contentAlignment = Alignment.Center) {
        val mm = p?.rainMm
        when {
            p == null -> {}
            mm == null -> Text("—", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            mm <= 0.0 -> Text("0", style = MaterialTheme.typography.labelMedium, color = cs.outline)
            else -> {
                val a = (0.18f + (mm / 6.0).toFloat().coerceIn(0f, 1f) * 0.6f)
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)).background(wx.rain.copy(alpha = a)), contentAlignment = Alignment.Center) {
                    Text(fmt1(mm), style = MaterialTheme.typography.labelMedium, color = if (a > 0.5f) Color.White else cs.onSurface, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** 3サイトの気温を折れ線で重ねる */
@Composable
private fun TempChart(times: List<LocalDateTime>, bySource: Map<Source, Map<LocalDateTime, HourPoint>>, tMin: Double, tMax: Double) {
    val cs = MaterialTheme.colorScheme
    val wx = LocalWx.current
    val grid = cs.outlineVariant
    val dayLine = cs.outline
    Canvas(Modifier.width(COL_W * times.size).height(CHART_H)) {
        val colW = COL_W.toPx()
        val top = 8.dp.toPx()
        val bottom = size.height - 8.dp.toPx()
        fun y(t: Double) = (bottom - (t - tMin) / (tMax - tMin).coerceAtLeast(1.0) * (bottom - top)).toFloat()

        val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
        listOf(top, (top + bottom) / 2, bottom).forEach { gy ->
            drawLine(grid, Offset(0f, gy), Offset(size.width, gy), 1.dp.toPx(), pathEffect = dash)
        }
        times.forEachIndexed { i, t ->
            if (t.hour == 0 && i > 0) drawLine(dayLine, Offset(i * colW, 0f), Offset(i * colW, size.height), 1.dp.toPx())
        }

        Source.entries.forEach { s ->
            val m = bySource[s].orEmpty()
            val color = wx.source(s)
            val pts = times.mapIndexedNotNull { i, t -> m[t]?.temp?.let { Offset(i * colW + colW / 2, y(it)) } }
            if (pts.size >= 2) {
                val path = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    for (k in 1 until pts.size) {
                        val p0 = pts[k - 1]; val p1 = pts[k]
                        val mx = (p0.x + p1.x) / 2
                        cubicTo(mx, p0.y, mx, p1.y, p1.x, p1.y)
                    }
                }
                drawPath(path, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            pts.forEach { drawCircle(color, 2.5.dp.toPx(), it) }
        }
    }
}

/* ---------------- 週間 ---------------- */

private val WCOL_W = 54.dp

/** 週間も1時間ごとと同じ横スクロールの表。サイトごとに 天気・最高・最低・降水確率、下に最高／最低気温のグラフ */
@Composable
private fun WeeklyContent(results: Map<Source, SourceResult<List<WeekDay>>>, onRetry: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val wx = LocalWx.current
    val today = LocalDate.now(JST)
    val bySource = Source.entries.associateWith { s -> (results[s] as? SourceResult.Ok)?.data.orEmpty().associateBy { it.date } }
    val dates = bySource.values.flatMap { it.keys }.filter { !it.isBefore(today) }.distinct().sorted().take(14)
    val temps = bySource.values.flatMap { m -> m.values.flatMap { listOfNotNull(it.high, it.low) } }
    val tMin = (temps.minOrNull() ?: 0) - 1.0
    val tMax = (temps.maxOrNull() ?: 1) + 1.0
    val rowsOf = { _: Source -> 3 } // 最高・最低・降水確率

    Row(Modifier.padding(bottom = 10.dp)) {
        val activeWkSources = app.sorakurabe.data.ACTIVE_SOURCES.filter { s ->
            val r = results[s]
            !(s == Source.SORAKURABE_AI && r is SourceResult.Failed && r.error == "DISABLED")
        }
        Column(Modifier.width(LABEL_W).padding(start = 12.dp)) {
            HeadLabel("日", 20.dp); HeadLabel("曜", 22.dp)
            activeWkSources.forEach { s ->
                Row(Modifier.height(SRC_H), verticalAlignment = Alignment.CenterVertically) {
                    SourceMark(s, 7.dp); Spacer(Modifier.width(4.dp))
                    Text(
                        s.short,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (results[s] is SourceResult.Failed) {
                    Spacer(Modifier.height(ICON_ROW_H + ROW_H * rowsOf(s)))
                } else {
                    HeadLabel("天気", ICON_ROW_H)
                    HeadLabel("最高", ROW_H); HeadLabel("最低", ROW_H); HeadLabel("降水", ROW_H)
                }
            }
            HeadLabel("差", ROW_H)
            Spacer(Modifier.height(6.dp))
            Box(Modifier.height(CHART_H).fillMaxWidth()) {
                Text("${tMax.roundToInt()}°", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.align(Alignment.TopStart))
                Text("気温", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterStart))
                Text("${tMin.roundToInt()}°", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.align(Alignment.BottomStart))
            }
        }
        Column(Modifier.horizontalScroll(rememberScrollState()).padding(end = 8.dp)) {
            Row(Modifier.height(20.dp)) {
                dates.forEachIndexed { i, d ->
                    Box(Modifier.width(WCOL_W), contentAlignment = Alignment.Center) {
                        Text(
                            when { d == today -> "今日"; d == today.plusDays(1) -> "明日"; i == 0 || d.dayOfMonth == 1 -> "${d.monthValue}/${d.dayOfMonth}"; else -> "${d.dayOfMonth}" },
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                            color = if (d == today) cs.primary else cs.onSurface,
                        )
                    }
                }
            }
            Row(Modifier.height(22.dp)) {
                dates.forEach { d ->
                    Box(Modifier.width(WCOL_W), contentAlignment = Alignment.Center) {
                        Text(
                            if (d == today || d == today.plusDays(1)) "${d.dayOfMonth}(${d.dow()})" else "(${d.dow()})",
                            style = MaterialTheme.typography.labelMedium,
                            color = when (d.dayOfWeek.value) { 6 -> wx.sat; 7 -> wx.sun; else -> cs.onSurfaceVariant },
                        )
                    }
                }
            }
            activeWkSources.forEach { s ->
                val m = bySource[s].orEmpty()
                Box(Modifier.height(SRC_H).width(WCOL_W * dates.size), contentAlignment = Alignment.CenterStart) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(wx.source(s).copy(alpha = 0.35f)))
                }
                val r = results[s]
                if (r is SourceResult.Failed) {
                    Box(Modifier.height(ICON_ROW_H + ROW_H * rowsOf(s)).width(WCOL_W * dates.size.coerceAtLeast(6)), contentAlignment = Alignment.CenterStart) {
                        SourceError(r.error, onRetry)
                    }
                    return@forEach
                }
                WRow(dates, ICON_ROW_H) { d -> m[d]?.let { WeatherIcon(it.weather, 30.dp) } ?: Text("—", color = cs.outline) }
                WRow(dates) { d -> m[d]?.high?.let { Text("$it°", style = MaterialTheme.typography.labelLarge, color = wx.high, fontWeight = FontWeight.SemiBold) } }
                WRow(dates) { d -> m[d]?.low?.let { Text("$it°", style = MaterialTheme.typography.labelLarge, color = wx.low, fontWeight = FontWeight.SemiBold) } }
                WRow(dates) { d ->
                    m[d]?.let { w ->
                        val p = w.pop
                        Text(p?.let { "$it%" } ?: "—", style = MaterialTheme.typography.labelMedium, color = if ((p ?: 0) >= 50) wx.rain else cs.onSurfaceVariant)
                    }
                }
            }
            // 4社の最高気温の差。3°以上は強調
            WRow(dates) { d ->
                val highs = Source.entries.mapNotNull { bySource[it]?.get(d)?.high }
                if (highs.size >= 2) {
                    val spread = highs.max() - highs.min()
                    if (spread >= 3) Surface(color = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer, shape = RoundedCornerShape(6.dp)) {
                        Text("${spread}°", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp))
                    } else Text("${spread}°", style = MaterialTheme.typography.labelMedium, color = cs.outline)
                }
            }
            Spacer(Modifier.height(6.dp))
            WeekChart(dates, bySource, tMin, tMax)
        }
    }
    Text(
        "差＝4社の最高気温の差（3°以上を強調）。グラフは実線が最高、点線が最低。Yahoo!天気は8日分、ソラクラベAIは10日分です。",
        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
    )
}

@Composable
private fun WRow(dates: List<LocalDate>, h: Dp = ROW_H, cell: @Composable (LocalDate) -> Unit) {
    Row(Modifier.height(h)) {
        dates.forEach { d -> Box(Modifier.width(WCOL_W), contentAlignment = Alignment.Center) { cell(d) } }
    }
}

/** 最高（実線）と最低（点線）をサイトごとに重ねる */
@Composable
private fun WeekChart(dates: List<LocalDate>, bySource: Map<Source, Map<LocalDate, WeekDay>>, tMin: Double, tMax: Double) {
    val cs = MaterialTheme.colorScheme
    val wx = LocalWx.current
    Canvas(Modifier.width(WCOL_W * dates.size).height(CHART_H)) {
        val colW = WCOL_W.toPx()
        val top = 8.dp.toPx()
        val bottom = size.height - 8.dp.toPx()
        fun y(t: Double) = (bottom - (t - tMin) / (tMax - tMin).coerceAtLeast(1.0) * (bottom - top)).toFloat()
        val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
        listOf(top, (top + bottom) / 2, bottom).forEach { gy ->
            drawLine(cs.outlineVariant, Offset(0f, gy), Offset(size.width, gy), 1.dp.toPx(), pathEffect = dash)
        }
        Source.entries.forEach { s ->
            val m = bySource[s].orEmpty()
            val color = wx.source(s)
            for (high in listOf(true, false)) {
                val pts = dates.mapIndexedNotNull { i, d -> (if (high) m[d]?.high else m[d]?.low)?.let { Offset(i * colW + colW / 2, y(it.toDouble())) } }
                if (pts.size >= 2) {
                    val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
                    drawPath(
                        path, color,
                        style = Stroke(if (high) 2.5.dp.toPx() else 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round,
                            pathEffect = if (high) null else PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
                    )
                }
                pts.forEach { drawCircle(color, if (high) 2.5.dp.toPx() else 2.dp.toPx(), it) }
            }
        }
    }
}
