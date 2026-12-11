@file:OptIn(ExperimentalMaterial3Api::class)

package app.sorakurabe.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.sorakurabe.data.DisasterBundle
import app.sorakurabe.data.DisasterRepository
import app.sorakurabe.data.JmaRegionPoly
import app.sorakurabe.data.QuakeDetail
import app.sorakurabe.data.QuakeItem
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

enum class DisasterMapMode(val label: String) {
    QUAKE("地震（EQMonitor風）"),
    WARNING("気象警報・注意報"),
}

// ===== 気象庁公式 警報・注意報レベル色 =====
private fun jmaWarningColor(level: Int): Color = when {
    level >= 5 -> Color(0xFF0C000C) // レベル5 特別警報（黒）
    level == 4 -> Color(0xFFAA00AA) // レベル4 危険警報（紫）
    level == 3 -> Color(0xFFFF2800) // レベル3 警報（赤）
    level == 2 -> Color(0xFFF2E700) // レベル2 注意報（黄）
    else -> Color(0xFFC8CED6)       // 発表なし（灰）
}

// ===== 気象庁 / EQMonitor 公式震度カラー =====
private fun eqIntensityColor(raw: String): Color = when (DisasterRepository.formatIntensityLabel(raw)) {
    "7" -> Color(0xFFB40068)
    "6強" -> Color(0xFFA50021)
    "6弱" -> Color(0xFFFF2800)
    "5強" -> Color(0xFFFF9900)
    "5弱" -> Color(0xFFFFE600)
    "4" -> Color(0xFFFAE696)
    "3" -> Color(0xFF0041FF)
    "2" -> Color(0xFF00AAFF)
    "1" -> Color(0xFF4A7298)
    else -> Color(0xFF334155)
}

private fun eqIntensityTextColor(raw: String): Color = when (DisasterRepository.formatIntensityLabel(raw)) {
    "4", "5弱" -> Color(0xFF111827)
    else -> Color.White
}

@Composable
fun DisasterTab(
    st: UiState,
    mode: DisasterMapMode,
    onModeChange: (DisasterMapMode) -> Unit,
    onRetry: () -> Unit,
) {
    val dis = st.disaster
    when {
        dis.data == null && dis.loading -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        dis.data == null -> {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("地震・警報データを取得できませんでした", style = MaterialTheme.typography.titleMedium)
                dis.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                TextButton(onClick = onRetry) { Text("再試行") }
            }
        }
        else -> {
            DisasterMapBody(
                bundle = dis.data,
                mode = mode,
                onModeChange = onModeChange,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun DisasterMapDialog(
    bundle: DisasterBundle,
    initialMode: DisasterMapMode,
    onClose: () -> Unit,
) {
    val uri = LocalUriHandler.current
    var mode by remember { mutableStateOf(initialMode) }
    val isQuake = mode == DisasterMapMode.QUAKE
    val bgContainer = if (isQuake) Color(0xFF0B1220) else MaterialTheme.colorScheme.surface

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            containerColor = bgContainer,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = if (isQuake) Color(0xFF0F172A) else Color(0xFF0B5AA2),
                        titleContentColor = Color.White,
                        navigationIconContentColor = Color.White,
                        actionIconContentColor = Color.White,
                    ),
                    title = {
                        Text(
                            if (isQuake) "地震情報マップ" else "気象警報・注意報マップ",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "閉じる")
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = {
                                uri.openUri(
                                    if (isQuake) DisasterRepository.YAHOO_QUAKE_URL
                                    else DisasterRepository.JMA_WARN_MAP_URL
                                )
                            }
                        ) {
                            Text(
                                if (isQuake) "Yahoo! ↗" else "気象庁 ↗",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                softWrap = false,
                                maxLines = 1,
                            )
                        }
                    },
                )
            },
        ) { pad ->
            DisasterMapBody(
                bundle = bundle,
                mode = mode,
                onModeChange = { mode = it },
                modifier = Modifier.padding(pad).fillMaxSize(),
            )
        }
    }
}

@Composable
private fun DisasterMapBody(
    bundle: DisasterBundle,
    mode: DisasterMapMode,
    onModeChange: (DisasterMapMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    var polygons by remember { mutableStateOf<List<JmaRegionPoly>>(emptyList()) }
    var polyLoading by remember { mutableStateOf(true) }

    var selectedQuake by remember { mutableStateOf(bundle.quakes.firstOrNull()) }
    var quakeDetail by remember { mutableStateOf<QuakeDetail?>(null) }
    var detailLoading by remember { mutableStateOf(false) }

    var selectedClass10 by remember { mutableStateOf<String?>(null) }

    // マップ視点（日本全体 or 震源中心）
    var centerLat by remember { mutableDoubleStateOf(36.5) }
    var centerLon by remember { mutableDoubleStateOf(137.8) }
    var zoom by remember { mutableFloatStateOf(5.2f) }

    LaunchedEffect(Unit) {
        polyLoading = true
        polygons = runCatching { DisasterRepository.loadRegionPolygons() }.getOrDefault(emptyList())
        polyLoading = false
    }

    LaunchedEffect(mode, selectedQuake) {
        if (mode == DisasterMapMode.QUAKE) {
            val q = selectedQuake
            if (q?.lat != null && q.lon != null) {
                centerLat = q.lat
                centerLon = q.lon
                zoom = 7.4f
            } else {
                centerLat = 36.5
                centerLon = 137.8
                zoom = 5.2f
            }
            val jf = q?.jsonFile
            if (jf != null) {
                detailLoading = true
                quakeDetail = DisasterRepository.loadQuakeDetail(jf)
                detailLoading = false
            } else {
                quakeDetail = null
            }
        } else {
            centerLat = 36.8
            centerLon = 138.0
            zoom = 5.3f
        }
    }

    val isQuake = mode == DisasterMapMode.QUAKE
    val bgContainer = if (isQuake) Color(0xFF0B1220) else MaterialTheme.colorScheme.surface
    val onBg = if (isQuake) Color(0xFFF1F5F9) else MaterialTheme.colorScheme.onSurface
    val subOnBg = if (isQuake) Color(0xFF94A3B8) else MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier.background(bgContainer)) {
        // モード切替
        SingleChoiceSegmentedButtonRow(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            DisasterMapMode.entries.forEachIndexed { idx, m ->
                SegmentedButton(
                    selected = mode == m,
                    onClick = { onModeChange(m) },
                    shape = SegmentedButtonDefaults.itemShape(idx, DisasterMapMode.entries.size),
                ) {
                    Text(m.label, maxLines = 1, softWrap = false)
                }
            }
        }

                // ===== 気象庁公式 class10s ポリゴン地図 =====
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                        .padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isQuake) Color(0xFF0A1424) else Color(0xFFA9D1F5))
                        .border(
                            1.dp,
                            if (isQuake) Color(0xFF1E293B) else Color(0xFF64748B).copy(alpha = 0.45f),
                            RoundedCornerShape(16.dp),
                        ),
                ) {
                    JmaChoroplethCanvas(
                        polygons = polygons,
                        mode = mode,
                        bundle = bundle,
                        selectedQuake = selectedQuake,
                        quakeDetail = quakeDetail,
                        selectedClass10 = selectedClass10,
                        centerLat = centerLat,
                        centerLon = centerLon,
                        zoom = zoom,
                        onPanZoom = { dLat, dLon, zFactor ->
                            zoom = (zoom + kotlin.math.log2(zFactor)).coerceIn(4.4f, 9.5f)
                            centerLat = (centerLat + dLat).coerceIn(22.0, 47.0)
                            centerLon = (centerLon + dLon).coerceIn(122.0, 150.0)
                        },
                        onSelectPolygon = { code ->
                            selectedClass10 = code
                        },
                    )

                    if (polyLoading) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Surface(color = Color.Black.copy(alpha = 0.65f), shape = RoundedCornerShape(12.dp)) {
                                Row(
                                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                    Text("気象庁ポリゴン地図を読み込み中…", color = Color.White, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }

                    // ズーム＆全体表示コントロール（左下）
                    Column(
                        Modifier.align(Alignment.BottomStart).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MapCircleButton(icon = Icons.Outlined.Add, desc = "拡大", dark = isQuake) {
                            zoom = (zoom + 0.8f).coerceAtMost(9.5f)
                        }
                        MapCircleButton(icon = Icons.Outlined.Remove, desc = "縮小", dark = isQuake) {
                            zoom = (zoom - 0.8f).coerceAtLeast(4.4f)
                        }
                        MapCircleButton(icon = Icons.Outlined.CenterFocusWeak, desc = "全国", dark = isQuake) {
                            centerLat = 36.8
                            centerLon = 138.0
                            zoom = 5.2f
                        }
                    }

                    // 凡例（右下：気象庁公式 / EQMonitor）
                    if (isQuake) {
                        EqLegendOverlay(Modifier.align(Alignment.BottomEnd).padding(8.dp))
                    } else {
                        JmaWarningLegendOverlay(Modifier.align(Alignment.BottomEnd).padding(8.dp))
                    }

                    // 選択中ポリゴンのツールチップ（上部）
                    if (!isQuake && selectedClass10 != null) {
                        val polyName = polygons.firstOrNull { it.code == selectedClass10 }?.name ?: ""
                        val cw = bundle.warningsByClass10[selectedClass10]
                        Surface(
                            color = Color(0xFF0F172A).copy(alpha = 0.90f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                        ) {
                            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                Text(
                                    if (cw != null) "${cw.prefName}（${cw.areaName}）" else polyName,
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    cw?.alerts?.joinToString("・") { it.name } ?: "発表中の警報・注意報なし",
                                    color = if (cw != null) Color(0xFFFDE047) else Color(0xFFCBD5E1),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }

                // ===== 下部パネル：EQMonitor風 地震詳細＆履歴 / 気象庁 警報一覧 =====
                if (isQuake) {
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // 選択中地震のEQMonitor風サマリーカード
                        selectedQuake?.let { q ->
                            item {
                                EqSelectedSummaryCard(q, quakeDetail, detailLoading)
                            }
                        }

                        // 各地の観測震度（詳細が取れた場合）
                        val prefs = quakeDetail?.prefIntensities.orEmpty()
                        if (prefs.isNotEmpty()) {
                            item {
                                Text(
                                    "各地の震度（気象庁詳細）",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = subOnBg,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 4.dp, start = 4.dp),
                                )
                            }
                            items(prefs.take(6)) { p ->
                                Surface(
                                    color = Color(0xFF151F32),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, Color(0xFF1E293B)),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        EqIntensityBox(p.maxInt, size = 34)
                                        Column(Modifier.weight(1f)) {
                                            Text(p.prefName, color = onBg, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                                            Text(
                                                p.cities.take(8).joinToString("・") { "${it.name}(${DisasterRepository.formatIntensityLabel(it.maxInt)})" },
                                                color = subOnBg,
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            Text(
                                "直近の地震履歴",
                                style = MaterialTheme.typography.labelLarge,
                                color = subOnBg,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                            )
                        }

                        items(bundle.quakes, key = { it.id }) { q ->
                            val isSel = q.id == selectedQuake?.id
                            Surface(
                                color = if (isSel) Color(0xFF1E293B) else Color(0xFF131C2E),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, if (isSel) eqIntensityColor(q.maxIntensity) else Color(0xFF1E293B)),
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                    selectedQuake = q
                                },
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    EqIntensityBox(q.maxIntensity, size = 40)
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            q.epicenter,
                                            color = onBg,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(q.timeText, color = subOnBg, style = MaterialTheme.typography.labelSmall, softWrap = false, maxLines = 1)
                                            Text("M${q.magnitude}", color = Color(0xFF38BDF8), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, softWrap = false, maxLines = 1)
                                            q.depthKm?.let {
                                                Text("深さ${it}km", color = subOnBg, style = MaterialTheme.typography.labelSmall, softWrap = false, maxLines = 1)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // 気象警報・注意報一覧
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (bundle.warnings.isEmpty()) {
                            item {
                                Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                                    Text("現在、全国に発表中の警報・注意報はありません", color = subOnBg)
                                }
                            }
                        } else {
                            items(bundle.warnings, key = { it.areaName }) { w ->
                                val isSel = selectedClass10 != null && w.class10Codes.contains(selectedClass10)
                                val lvlColor = jmaWarningColor(w.maxLevel)
                                Surface(
                                    color = if (isSel) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceContainerLow,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(if (isSel) 2.dp else 1.dp, if (isSel) lvlColor else MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                        val code = w.class10Codes.firstOrNull()
                                        selectedClass10 = code
                                        val poly = polygons.firstOrNull { it.code == code }
                                        if (poly != null) {
                                            centerLat = poly.centerLat
                                            centerLon = poly.centerLon
                                            zoom = 7.2f
                                        } else if (w.lat != null && w.lon != null) {
                                            centerLat = w.lat
                                            centerLon = w.lon
                                            zoom = 7.0f
                                        }
                                    },
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            Modifier
                                                .size(14.dp)
                                                .clip(RoundedCornerShape(3.dp))
                                                .background(lvlColor)
                                                .border(1.dp, Color(0xFF334155), RoundedCornerShape(3.dp))
                                        )
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(w.areaName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                            Row(
                                                Modifier.horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                w.alerts.forEach { al ->
                                                    val c = jmaWarningColor(al.level)
                                                    val fg = if (al.level == 2) Color(0xFF111827) else Color.White
                                                    Surface(color = c, shape = RoundedCornerShape(6.dp)) {
                                                        Text(
                                                            al.name,
                                                            color = fg,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Bold,
                                                            softWrap = false,
                                                            maxLines = 1,
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
}

@Composable
private fun EqSelectedSummaryCard(q: QuakeItem, detail: QuakeDetail?, loading: Boolean) {
    val c = eqIntensityColor(q.maxIntensity)
    val tsunami = detail?.tsunamiText
    val tsunamiSafe = tsunami != null && tsunami.contains("心配はありません")
    Surface(
        color = Color(0xFF151F32),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.5.dp, c.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EqIntensityBox(q.maxIntensity, size = 54)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(q.epicenter, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(q.timeText, color = Color(0xFF94A3B8), style = MaterialTheme.typography.labelMedium, softWrap = false, maxLines = 1)
                        Text("M${q.magnitude}", color = Color(0xFF38BDF8), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, softWrap = false, maxLines = 1)
                        q.depthKm?.let {
                            Text("深さ約${it}km", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelMedium, softWrap = false, maxLines = 1)
                        }
                    }
                }
            }
            if (loading) {
                Text("各地の震度詳細を取得中…", color = Color(0xFF94A3B8), style = MaterialTheme.typography.labelSmall)
            } else if (tsunami != null) {
                Surface(
                    color = if (tsunamiSafe) Color(0xFF0F3D3E) else Color(0xFF7F1D1D),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        tsunami,
                        color = if (tsunamiSafe) Color(0xFF5EEAD4) else Color(0xFFFCA5A5),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EqIntensityBox(raw: String, size: Int) {
    val label = DisasterRepository.formatIntensityLabel(raw)
    val bg = eqIntensityColor(label)
    val fg = eqIntensityTextColor(label)
    Box(
        Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (size >= 48) {
                Text("最大震度", color = fg.copy(alpha = 0.85f), fontSize = 9.sp, lineHeight = 10.sp, softWrap = false, maxLines = 1)
            }
            Text(
                label,
                color = fg,
                fontSize = if (size >= 48) 20.sp else 14.sp,
                fontWeight = FontWeight.ExtraBold,
                softWrap = false,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MapCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    dark: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = if (dark) Color(0xFF1E293B).copy(alpha = 0.92f) else Color.White.copy(alpha = 0.94f),
        shadowElevation = 3.dp,
        modifier = Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, desc, tint = if (dark) Color.White else Color(0xFF0F172A), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun JmaWarningLegendOverlay(modifier: Modifier = Modifier) {
    val rows = listOf(
        Color(0xFF0C000C) to "レベル5 特別警報",
        Color(0xFFAA00AA) to "レベル4 危険警報",
        Color(0xFFFF2800) to "レベル3 警報",
        Color(0xFFF2E700) to "レベル2 注意報",
        Color(0xFFC8CED6) to "発表なし",
    )
    Surface(
        color = Color.White.copy(alpha = 0.93f),
        shape = RoundedCornerShape(8.dp),
        shadowElevation = 3.dp,
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            rows.forEach { (col, label) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(10.dp).background(col).border(0.5.dp, Color(0xFF334155)))
                    Text(label, fontSize = 9.sp, lineHeight = 11.sp, color = Color(0xFF111827), fontWeight = FontWeight.Medium, softWrap = false, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun EqLegendOverlay(modifier: Modifier = Modifier) {
    val items = listOf("1", "2", "3", "4", "5弱", "5強", "6弱", "6強", "7")
    Surface(
        color = Color(0xFF0F172A).copy(alpha = 0.90f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, Color(0xFF334155)),
        modifier = modifier,
    ) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            items.forEach { s ->
                Box(
                    Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(eqIntensityColor(s))
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Text(s, fontSize = 8.sp, color = eqIntensityTextColor(s), fontWeight = FontWeight.Bold, softWrap = false, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun JmaChoroplethCanvas(
    polygons: List<JmaRegionPoly>,
    mode: DisasterMapMode,
    bundle: DisasterBundle,
    selectedQuake: QuakeItem?,
    quakeDetail: QuakeDetail?,
    selectedClass10: String?,
    centerLat: Double,
    centerLon: Double,
    zoom: Float,
    onPanZoom: (Double, Double, Float) -> Unit,
    onSelectPolygon: (String) -> Unit,
) {
    val isQuake = mode == DisasterMapMode.QUAKE
    val borderStrokeColor = if (isQuake) Color(0xFF475569) else Color(0xFF334155)
    val defaultFillColor = if (isQuake) Color(0xFF1E293B) else Color(0xFFC8CED6)

    // 全153区域の Path を基準座標系（scale = 10000f）で1回だけ事前構築してGPUキャッシュ！
    // パン・ズーム時は頂点ループも Path 生成もゼロで行列変換のみ実行 → 120fps動作
    val baseScale = 10_000f
    val cachedPaths = remember(polygons) {
        polygons.map { poly ->
            val path = Path()
            poly.ringsMercator.forEach { arr ->
                if (arr.size < 6) return@forEach
                path.moveTo(arr[0] * baseScale, arr[1] * baseScale)
                var i = 2
                while (i + 1 < arr.size) {
                    path.lineTo(arr[i] * baseScale, arr[i + 1] * baseScale)
                    i += 2
                }
                path.close()
            }
            poly.code to path
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(centerLat, centerLon, zoom) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    val worldPx = 256.0 * 2.0.pow(zoom.toDouble())
                    val dLon = -pan.x / worldPx * 360.0
                    val dLat = pan.y / worldPx * 360.0 * cos(Math.toRadians(centerLat))
                    onPanZoom(dLat, dLon, gestureZoom)
                }
            }
            .pointerInput(polygons, centerLat, centerLon, zoom) {
                detectTapGestures { tap ->
                    if (polygons.isEmpty()) return@detectTapGestures
                    val w = size.width.toDouble()
                    val h = size.height.toDouble()
                    val worldPx = 256.0 * 2.0.pow(zoom.toDouble())
                    val cx = normMercX(centerLon) * worldPx
                    val cy = normMercY(centerLat) * worldPx
                    val hit = polygons.minByOrNull { p ->
                        val px = w / 2.0 + (p.centerMx * worldPx - cx)
                        val py = h / 2.0 + (p.centerMy * worldPx - cy)
                        val dx = px - tap.x
                        val dy = py - tap.y
                        dx * dx + dy * dy
                    }
                    if (hit != null) onSelectPolygon(hit.code)
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val worldPx = (256.0 * 2.0.pow(zoom.toDouble())).toFloat()
            val cx = normMercX(centerLon).toFloat() * worldPx
            val cy = normMercY(centerLat).toFloat() * worldPx
            val s = worldPx / baseScale
            val areaIntensities = quakeDetail?.areaIntensities.orEmpty()
            val normalStrokeW = (0.75.dp.toPx() / s).coerceAtLeast(0.05f)
            val selStrokeW = (2.4.dp.toPx() / s).coerceAtLeast(0.15f)

            // 1. GPU行列変換で全153区域を一括描画（毎フレームのPath生成・三角関数計算ゼロ）
            withTransform({
                translate(left = w / 2f - cx, top = h / 2f - cy)
                scale(scaleX = s, scaleY = s, pivot = Offset.Zero)
            }) {
                val normalStroke = Stroke(width = normalStrokeW, join = StrokeJoin.Round)
                val selStroke = Stroke(width = selStrokeW, join = StrokeJoin.Round)
                cachedPaths.forEach { (code, path) ->
                    val fill = if (isQuake) {
                        val inten = areaIntensities[code]
                        if (inten != null) eqIntensityColor(inten) else defaultFillColor
                    } else {
                        val cw = bundle.warningsByClass10[code]
                        if (cw != null) jmaWarningColor(cw.maxLevel) else defaultFillColor
                    }
                    val isSelected = !isQuake && code == selectedClass10
                    drawPath(path, color = fill, style = Fill)
                    drawPath(
                        path,
                        color = if (isSelected) Color(0xFF0EA5E9) else borderStrokeColor,
                        style = if (isSelected) selStroke else normalStroke,
                    )
                }
            }

            // 2. 地震モード：EQMonitor風の赤い「×」震源マーカーを描画
            if (isQuake) {
                selectedQuake?.let { q ->
                    if (q.lat != null && q.lon != null) {
                        val pt = Offset(
                            w / 2f + (normMercX(q.lon).toFloat() * worldPx - cx),
                            h / 2f + (normMercY(q.lat).toFloat() * worldPx - cy),
                        )
                        val arm = 10.dp.toPx()
                        val ringColor = eqIntensityColor(q.maxIntensity)
                        drawCircle(ringColor.copy(alpha = 0.22f), radius = 38.dp.toPx(), center = pt)
                        drawCircle(ringColor.copy(alpha = 0.55f), radius = 38.dp.toPx(), center = pt, style = Stroke(1.5.dp.toPx()))
                        drawLine(Color.White, Offset(pt.x - arm, pt.y - arm), Offset(pt.x + arm, pt.y + arm), strokeWidth = 6.dp.toPx(), cap = StrokeCap.Round)
                        drawLine(Color.White, Offset(pt.x + arm, pt.y - arm), Offset(pt.x - arm, pt.y + arm), strokeWidth = 6.dp.toPx(), cap = StrokeCap.Round)
                        drawLine(Color(0xFFFF2800), Offset(pt.x - arm, pt.y - arm), Offset(pt.x + arm, pt.y + arm), strokeWidth = 3.2.dp.toPx(), cap = StrokeCap.Round)
                        drawLine(Color(0xFFFF2800), Offset(pt.x + arm, pt.y - arm), Offset(pt.x - arm, pt.y + arm), strokeWidth = 3.2.dp.toPx(), cap = StrokeCap.Round)
                    }
                }
            }
        }
    }
}

private fun normMercX(lon: Double): Double = (lon + 180.0) / 360.0

private fun normMercY(lat: Double): Double {
    val rad = Math.toRadians(lat.coerceIn(-85.0, 85.0))
    return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0
}
