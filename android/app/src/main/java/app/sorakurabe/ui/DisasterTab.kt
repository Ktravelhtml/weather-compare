@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.sorakurabe.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberStandardBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.sorakurabe.BuildConfig
import app.sorakurabe.data.Alert
import app.sorakurabe.data.DisasterBundle
import app.sorakurabe.data.DisasterRepository
import app.sorakurabe.data.JST
import app.sorakurabe.data.JmaRegionPoly
import app.sorakurabe.data.PrefWarning
import app.sorakurabe.data.QuakeDetail
import app.sorakurabe.data.QuakeItem
import app.sorakurabe.data.QuakePrefIntensity
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.ComposeMapColorScheme
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.Polygon
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberMarkerState
import kotlinx.coroutines.launch
import java.time.Instant

enum class DisasterMapMode(val label: String) {
    QUAKE("地震"),
    WARNING("警報・注意報"),
}

// ===== 気象庁 警報・注意報 レベル色 =====
internal fun jmaWarningColor(level: Int): Color = when {
    level >= 5 -> Color(0xFF0C000C) // レベル5 特別警報（黒）
    level == 4 -> Color(0xFFAA00AA) // レベル4 危険警報（紫）
    level == 3 -> Color(0xFFFF2800) // レベル3 警報（赤）
    level == 2 -> Color(0xFFF2E700) // レベル2 注意報（黄）
    else -> Color(0xFFC8CED6)       // 発表なし（灰）
}

internal fun warningChipTextColor(level: Int): Color =
    if (level == 2) Color(0xFF111827) else Color.White

// ===== 気象庁 / EQMonitor 風 震度カラー =====
internal fun eqIntensityColor(raw: String): Color = when (DisasterRepository.formatIntensityLabel(raw)) {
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

internal fun eqIntensityTextColor(raw: String): Color =
    if (DisasterRepository.formatIntensityLabel(raw) in setOf("4", "5弱")) Color(0xFF111827) else Color.White

/** 震度バッジ（最大震度 n） */
@Composable
internal fun IntensityBadge(raw: String, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val label = DisasterRepository.formatIntensityLabel(raw)
    val bg = eqIntensityColor(raw)
    val fg = eqIntensityTextColor(raw)
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.25f))
            .background(bg)
            .semantics { contentDescription = "最大震度 $label" },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (size >= 48.dp) {
                Text(
                    "最大震度",
                    color = fg.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelSmall,
                    softWrap = false,
                    maxLines = 1,
                )
            }
            Text(
                label,
                color = fg,
                style = if (size >= 48.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.ExtraBold,
                softWrap = false,
                maxLines = 1,
            )
        }
    }
}

/** 警報・注意報のチップ（折り返し表示） */
@Composable
internal fun WarningChips(alerts: List<Alert>, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        alerts.forEach { al ->
            Surface(color = jmaWarningColor(al.level), shape = RoundedCornerShape(6.dp)) {
                Text(
                    al.name,
                    color = warningChipTextColor(al.level),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    softWrap = false,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
fun DisasterTab(
    st: UiState,
    mode: DisasterMapMode,
    onModeChange: (DisasterMapMode) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    val dis = st.disaster
    when {
        dis.data == null && dis.loading -> {
            Column(
                modifier.fillMaxSize().statusBarsPadding().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(14.dp))
                Text(
                    "地震・警報データを読み込み中…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        dis.data == null -> {
            Column(
                modifier.fillMaxSize().statusBarsPadding().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    Icons.Outlined.CloudOff,
                    null,
                    modifier = Modifier.size(44.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Text("地震・警報データを取得できませんでした", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                dis.error?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(16.dp))
                FilledTonalButton(onClick = onRetry) { Text("再試行") }
            }
        }
        else -> {
            DisasterMapBody(
                st = st,
                bundle = dis.data,
                mode = mode,
                onModeChange = onModeChange,
                onRefresh = onRetry,
                bottomInset = bottomInset,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun DisasterMapBody(
    st: UiState,
    bundle: DisasterBundle,
    mode: DisasterMapMode,
    onModeChange: (DisasterMapMode) -> Unit,
    onRefresh: () -> Unit,
    bottomInset: Dp,
    modifier: Modifier = Modifier,
) {
    var polygons by remember { mutableStateOf<List<JmaRegionPoly>>(emptyList()) }
    var polyLoading by remember { mutableStateOf(true) }

    var selectedQuake by remember { mutableStateOf(bundle.quakes.firstOrNull()) }
    var quakeDetail by remember { mutableStateOf<QuakeDetail?>(null) }
    var detailLoading by remember { mutableStateOf(false) }

    var selectedClass10 by remember { mutableStateOf<String?>(null) }

    val isQuake = mode == DisasterMapMode.QUAKE
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(LatLng(36.5, 137.8), 5.0f)
    }
    val sheetState = rememberStandardBottomSheetState(
        SheetValue.PartiallyExpanded,
        { true },
        true,
    )
    val scaffoldState = rememberBottomSheetScaffoldState(bottomSheetState = sheetState)

    LaunchedEffect(Unit) {
        polyLoading = true
        polygons = runCatching { DisasterRepository.loadRegionPolygons() }.getOrDefault(emptyList())
        polyLoading = false
    }

    LaunchedEffect(selectedQuake?.jsonFile) {
        val jf = selectedQuake?.jsonFile
        if (jf != null) {
            detailLoading = true
            quakeDetail = runCatching { DisasterRepository.loadQuakeDetail(jf) }.getOrNull()
            detailLoading = false
        } else {
            quakeDetail = null
        }
    }

    // モード切替・地震選択に合わせてカメラを移動（MAPS_API_KEY 未設定時は呼ばない）
    LaunchedEffect(mode, selectedQuake?.id) {
        if (BuildConfig.MAPS_API_KEY.isBlank()) return@LaunchedEffect
        val target = if (mode == DisasterMapMode.QUAKE) {
            val q = selectedQuake
            if (q?.lat != null && q.lon != null) LatLng(q.lat, q.lon) to 7.2f else LatLng(36.5, 137.8) to 5.0f
        } else {
            LatLng(36.8, 138.0) to 5.1f
        }
        runCatching {
            cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(target.first, target.second), 450)
        }
    }

    val regionPoints: List<List<List<LatLng>>> = remember(polygons) {
        polygons.map { p -> p.rings.map { ring -> ring.map { LatLng(it.first, it.second) } } }
    }
    val polyByCode = remember(polygons) { polygons.associateBy { it.code } }

    BottomSheetScaffold(
        modifier = modifier.fillMaxSize().padding(bottom = bottomInset),
        scaffoldState = scaffoldState,
        sheetPeekHeight = 156.dp,
        sheetSwipeEnabled = true,
        sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        sheetContainerColor = cs.surface,
        sheetDragHandle = { BottomSheetDefaults.DragHandle() },
        sheetContent = {
            DisasterSheet(
                st = st,
                bundle = bundle,
                mode = mode,
                selectedQuake = selectedQuake,
                quakeDetail = quakeDetail,
                detailLoading = detailLoading,
                selectedClass10 = selectedClass10,
                onSelectQuake = { selectedQuake = it },
                onSelectWarning = { w ->
                    val code = w.class10Codes.firstOrNull()
                    selectedClass10 = code
                    val poly = code?.let { polyByCode[it] }
                    val target = when {
                        poly != null -> LatLng(poly.centerLat, poly.centerLon) to 7.2f
                        w.lat != null && w.lon != null -> LatLng(w.lat, w.lon) to 7.0f
                        else -> null
                    }
                    if (target != null && BuildConfig.MAPS_API_KEY.isNotBlank()) {
                        scope.launch {
                            runCatching {
                                cameraPositionState.animate(
                                    CameraUpdateFactory.newLatLngZoom(target.first, target.second),
                                    400,
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { _ ->
        Box(Modifier.fillMaxSize()) {
            if (BuildConfig.MAPS_API_KEY.isBlank()) {
                Box(
                    Modifier.fillMaxSize().background(cs.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    MissingMapsKeyMessage()
                }
            } else {
                GoogleMap(
                    modifier = Modifier.fillMaxSize(),
                    cameraPositionState = cameraPositionState,
                    properties = MapProperties(
                        minZoomPreference = 3.8f,
                        maxZoomPreference = 10.5f,
                    ),
                    uiSettings = MapUiSettings(
                        zoomControlsEnabled = false,
                        compassEnabled = true,
                        mapToolbarEnabled = false,
                        myLocationButtonEnabled = false,
                        tiltGesturesEnabled = false,
                        rotationGesturesEnabled = true,
                    ),
                    mapColorScheme = if (isQuake) ComposeMapColorScheme.DARK else ComposeMapColorScheme.FOLLOW_SYSTEM,
                    contentPadding = PaddingValues(top = 136.dp, bottom = 172.dp),
                    contentDescription = if (isQuake) "地震マップ" else "気象警報・注意報マップ",
                ) {
                    if (!polyLoading) {
                        polygons.forEachIndexed { pIdx, p ->
                            val fill = regionFillColor(p.code, isQuake, bundle, quakeDetail)
                            val selected = !isQuake && p.code == selectedClass10
                            regionPoints[pIdx].forEachIndexed { rIdx, pts ->
                                key(p.code, rIdx) {
                                    Polygon(
                                        points = pts,
                                        clickable = !isQuake,
                                        fillColor = fill,
                                        strokeColor = if (selected) Color(0xFF0EA5E9) else if (isQuake) Color(0xFF475569) else Color(0xFF334155),
                                        strokeWidth = if (selected) 3f else 1f,
                                        zIndex = if (selected) 2f else 0f,
                                        onClick = { selectedClass10 = p.code },
                                    )
                                }
                            }
                        }
                    }
                    if (isQuake) {
                        selectedQuake?.let { q ->
                            if (q.lat != null && q.lon != null) {
                                val c = eqIntensityColor(q.maxIntensity)
                                Circle(
                                    center = LatLng(q.lat, q.lon),
                                    radius = 55000.0,
                                    fillColor = c.copy(alpha = 0.18f),
                                    strokeColor = c.copy(alpha = 0.65f),
                                    strokeWidth = 2f,
                                )
                                Marker(
                                    state = rememberMarkerState(key = q.id, position = LatLng(q.lat, q.lon)),
                                    icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED),
                                    zIndex = 3f,
                                )
                            }
                        }
                    }
                }
            }

            // 上部オーバーレイ：モード切替＋現在地ステータス
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ModeSelector(mode, onModeChange)
                StatusBarChip(st, bundle, onRefresh)
            }

            // 右：ズーム・全国表示（MAPS_API_KEY 有効時のみ）
            if (BuildConfig.MAPS_API_KEY.isNotBlank()) {
                Column(
                    Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    MapCircleButton(icon = Icons.Filled.Add, desc = "拡大") {
                        scope.launch { runCatching { cameraPositionState.animate(CameraUpdateFactory.zoomIn(), 250) } }
                    }
                    MapCircleButton(icon = Icons.Filled.Remove, desc = "縮小") {
                        scope.launch { runCatching { cameraPositionState.animate(CameraUpdateFactory.zoomOut(), 250) } }
                    }
                    MapCircleButton(icon = Icons.Outlined.CenterFocusWeak, desc = "全国表示に戻す") {
                        val target = if (isQuake) LatLng(36.5, 137.8) to 5.0f else LatLng(36.8, 138.0) to 5.1f
                        scope.launch {
                            runCatching {
                                cameraPositionState.animate(
                                    CameraUpdateFactory.newLatLngZoom(target.first, target.second),
                                    350,
                                )
                            }
                        }
                    }
                }
            }

            // 凡例（折りたたみ）
            LegendChip(
                isQuake = isQuake,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 168.dp),
            )
        }
    }
}

private fun regionFillColor(
    code: String,
    isQuake: Boolean,
    bundle: DisasterBundle,
    quakeDetail: QuakeDetail?,
): Color = if (isQuake) {
    quakeDetail?.areaIntensities?.get(code)?.let { eqIntensityColor(it) } ?: Color(0xFF1E293B)
} else {
    bundle.warningsByClass10[code]?.let { jmaWarningColor(it.maxLevel) } ?: Color(0xFFC8CED6)
}

/* ================================ オーバーレイ ================================ */

@Composable
private fun ModeSelector(mode: DisasterMapMode, onModeChange: (DisasterMapMode) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.surface.copy(alpha = 0.92f),
        shadowElevation = 2.dp,
    ) {
        SingleChoiceSegmentedButtonRow(Modifier.padding(4.dp)) {
            DisasterMapMode.entries.forEachIndexed { idx, m ->
                SegmentedButton(
                    selected = mode == m,
                    onClick = { onModeChange(m) },
                    shape = SegmentedButtonDefaults.itemShape(idx, DisasterMapMode.entries.size),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = cs.primary,
                        activeContentColor = cs.onPrimary,
                        inactiveContainerColor = Color.Transparent,
                        inactiveContentColor = cs.onSurface,
                    ),
                ) {
                    Text(m.label, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun StatusBarChip(st: UiState, bundle: DisasterBundle, onRefresh: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ex = st.extras.data
    val alerts = ex?.alerts.orEmpty()
    val updated = Instant.ofEpochMilli(bundle.fetchedAt).atZone(JST).format(HHMM)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cs.surface.copy(alpha = 0.92f),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Outlined.Shield,
                null,
                tint = if (alerts.isEmpty()) Color(0xFF2E7D32) else jmaWarningColor(alerts.maxOf { it.level }),
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (alerts.isEmpty()) "${st.city.name}：警報・注意報はありません"
                else "${st.city.name}：${alerts.joinToString("・") { it.name }}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text("$updated 更新", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            IconButton(onClick = onRefresh, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Outlined.Refresh, "更新", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun LegendChip(isQuake: Boolean, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Column(
        modifier,
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (open) {
            if (isQuake) EqLegendOverlay() else JmaWarningLegendOverlay()
        }
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = cs.surface.copy(alpha = 0.92f),
            shadowElevation = 2.dp,
            modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { open = !open },
        ) {
            Text(
                if (open) "凡例を閉じる" else "凡例",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun MapCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    FilledTonalIconButton(
        onClick = onClick,
        modifier = Modifier.size(40.dp),
        shape = CircleShape,
    ) {
        Icon(icon, desc, modifier = Modifier.size(20.dp), tint = cs.onSecondaryContainer)
    }
}

@Composable
private fun JmaWarningLegendOverlay(modifier: Modifier = Modifier) {
    val rows = listOf(
        Color(0xFF0C000C) to "特別警報",
        Color(0xFFAA00AA) to "危険警報",
        Color(0xFFFF2800) to "警報",
        Color(0xFFF2E700) to "注意報",
        Color(0xFFC8CED6) to "発表なし",
    )
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surface.copy(alpha = 0.93f),
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 2.dp,
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            rows.forEach { (col, label) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(11.dp).clip(RoundedCornerShape(3.dp)).background(col).border(0.5.dp, cs.outlineVariant, RoundedCornerShape(3.dp)))
                    Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurface, maxLines = 1, softWrap = false)
                }
            }
            Text(
                "区域: 気象庁 class10s",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EqLegendOverlay(modifier: Modifier = Modifier) {
    val items = listOf("1", "2", "3", "4", "5弱", "5強", "6弱", "6強", "7")
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surface.copy(alpha = 0.93f),
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 2.dp,
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                items.forEach { s ->
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(eqIntensityColor(s))
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    ) {
                        Text(
                            s,
                            style = MaterialTheme.typography.labelSmall,
                            color = eqIntensityTextColor(s),
                            fontWeight = FontWeight.Bold,
                            softWrap = false,
                            maxLines = 1,
                        )
                    }
                }
            }
            Text(
                "区域: 気象庁 class10s",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

/* ================================ ボトムシート ================================ */

@Composable
private fun DisasterSheet(
    st: UiState,
    bundle: DisasterBundle,
    mode: DisasterMapMode,
    selectedQuake: QuakeItem?,
    quakeDetail: QuakeDetail?,
    detailLoading: Boolean,
    selectedClass10: String?,
    onSelectQuake: (QuakeItem) -> Unit,
    onSelectWarning: (PrefWarning) -> Unit,
) {
    val isQuake = mode == DisasterMapMode.QUAKE
    LazyColumn(
        Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            if (isQuake) {
                val q = selectedQuake
                if (q != null) {
                    QuakeSheetHeader(q, quakeDetail, detailLoading)
                } else {
                    Text(
                        "地震情報がありません",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                WarningSheetHeader(st, bundle)
            }
        }

        if (isQuake) {
            val prefs = quakeDetail?.prefIntensities.orEmpty()
            if (prefs.isNotEmpty()) {
                item { SectionTitle("各地の震度", "気象庁 詳細") }
                items(prefs.take(8)) { p -> PrefIntensityRow(p) }
            }
            item { SectionTitle("最近の地震履歴", "${bundle.quakes.size}件") }
            if (bundle.quakes.isEmpty()) {
                item { EmptyInfoCard("最近の地震情報はありません") }
            } else {
                items(bundle.quakes, key = { it.id }) { q ->
                    QuakeHistoryRow(q, selected = q.id == selectedQuake?.id) { onSelectQuake(q) }
                }
            }
        } else {
            item {
                SectionTitle(
                    "警報・注意報",
                    if (bundle.warnings.isEmpty()) null else "${bundle.warnings.size}地域",
                )
            }
            if (bundle.warnings.isEmpty()) {
                item { EmptyInfoCard("現在、全国に発表中の警報・注意報はありません") }
            } else {
                items(bundle.warnings, key = { it.areaName }) { w ->
                    WarningAreaRow(w, selected = selectedClass10 != null && w.class10Codes.contains(selectedClass10)) {
                        onSelectWarning(w)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuakeSheetHeader(q: QuakeItem, detail: QuakeDetail?, loading: Boolean) {
    val cs = MaterialTheme.colorScheme
    val tsunami = detail?.tsunamiText
    val tsunamiSafe = tsunami != null && tsunami.contains("津波の心配はありません")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IntensityBadge(q.maxIntensity, size = 46.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    q.epicenter,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(q.timeText, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    Text("M${q.magnitude}", color = cs.primary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    q.depthKm?.let {
                        Text("深さ${it}km", color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Text("各地の震度詳細を取得中…", color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
        } else if (tsunami != null) {
            Surface(
                color = if (tsunamiSafe) cs.tertiaryContainer else cs.errorContainer,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    tsunami,
                    color = if (tsunamiSafe) cs.onTertiaryContainer else cs.onErrorContainer,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun WarningSheetHeader(st: UiState, bundle: DisasterBundle) {
    val cs = MaterialTheme.colorScheme
    val ex = st.extras.data
    val alerts = ex?.alerts.orEmpty()
    val updated = Instant.ofEpochMilli(bundle.fetchedAt).atZone(JST).format(HHMM)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                Icons.Outlined.Shield,
                null,
                tint = if (alerts.isEmpty()) Color(0xFF2E7D32) else jmaWarningColor(alerts.maxOf { it.level }),
                modifier = Modifier.size(20.dp),
            )
            Text(
                if (alerts.isEmpty()) "${st.city.name}：警報・注意報はありません"
                else "${st.city.name}：${alerts.joinToString("・") { it.name }}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            "全国 ${bundle.warnings.size} 地域で発表中 ・ $updated 更新",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
}

/* ================================ リスト ================================ */

@Composable
private fun PrefIntensityRow(p: QuakePrefIntensity) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            IntensityBadge(p.maxInt, size = 36.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(p.prefName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Text(
                    p.cities.take(8).joinToString("・") { "${it.name}(${DisasterRepository.formatIntensityLabel(it.maxInt)})" },
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun QuakeHistoryRow(q: QuakeItem, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val intensityColor = eqIntensityColor(q.maxIntensity)
    Surface(
        color = if (selected) cs.secondaryContainer else cs.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) intensityColor else Color.Transparent),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            IntensityBadge(q.maxIntensity, size = 42.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    q.epicenter,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(q.timeText, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                    Text("M${q.magnitude}", color = cs.primary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    q.depthKm?.let {
                        Text("深さ${it}km", color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun WarningAreaRow(w: PrefWarning, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val lvlColor = jmaWarningColor(w.maxLevel)
    Surface(
        color = if (selected) cs.secondaryContainer else cs.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) lvlColor else Color.Transparent),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .padding(top = 3.dp)
                    .size(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(lvlColor)
                    .border(0.5.dp, cs.outlineVariant, RoundedCornerShape(4.dp))
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(w.areaName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                WarningChips(w.alerts)
            }
        }
    }
}

@Composable
private fun EmptyInfoCard(text: String) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}
