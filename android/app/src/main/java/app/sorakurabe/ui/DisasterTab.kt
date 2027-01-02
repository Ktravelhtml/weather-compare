@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.sorakurabe.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.Waves
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.sorakurabe.BuildConfig
import app.sorakurabe.data.Alert
import app.sorakurabe.data.City
import app.sorakurabe.data.DisasterBundle
import app.sorakurabe.data.DisasterRepository
import app.sorakurabe.data.JST
import app.sorakurabe.data.JmaRegionPoly
import app.sorakurabe.data.PrefWarning
import app.sorakurabe.data.QuakeDetail
import app.sorakurabe.data.QuakeItem
import app.sorakurabe.data.QuakePrefIntensity
import app.sorakurabe.data.TsunamiItem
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
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.tan

enum class DisasterMapMode(val label: String) {
    QUAKE("地震"),
    WARNING("警報・注意報"),
}

private enum class WarningFilterMode(val label: String) {
    ALL("すべて"),
    SEVERE("警報以上"),
    NEARBY("現在地周辺"),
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

// ===== 気象庁 震度階級カラー =====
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

private fun tsunamiBannerColor(level: Int): Color = when {
    level >= 4 -> Color(0xFF9333EA)
    level == 3 -> Color(0xFFDC2626)
    level == 2 -> Color(0xFFD97706)
    else -> Color(0xFF0F766E)
}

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
            Surface(color = jmaWarningColor(al.level), shape = RoundedCornerShape(7.dp)) {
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
                    "気象庁の地震・警報・津波データを読み込み中…",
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
                Text("防災データを取得できませんでした", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
    var warningFilter by remember { mutableStateOf(WarningFilterMode.ALL) }

    // 自前ベクター日本地図のカメラ状態（Google Maps APIキー不要でフル動作）
    var vecCenterLat by remember { mutableFloatStateOf(36.4f) }
    var vecCenterLon by remember { mutableFloatStateOf(137.8f) }
    var vecZoom by remember { mutableFloatStateOf(1.1f) } // 1.0 = 日本全国

    val isQuake = mode == DisasterMapMode.QUAKE
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val hasGoogleMaps = BuildConfig.MAPS_API_KEY.isNotBlank()
    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(LatLng(36.5, 137.8), 5.0f)
    }
    val sheetState = rememberStandardBottomSheetState(
        SheetValue.PartiallyExpanded,
        { true },
        true,
    )
    val scaffoldState = rememberBottomSheetScaffoldState(bottomSheetState = sheetState)

    fun moveCamera(lat: Double, lon: Double, googleZoom: Float, vectorZoom: Float) {
        vecCenterLat = lat.toFloat()
        vecCenterLon = lon.toFloat()
        vecZoom = vectorZoom
        if (hasGoogleMaps) {
            scope.launch {
                runCatching {
                    cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), googleZoom), 420)
                }
            }
        }
    }

    fun focusJapan() {
        moveCamera(36.4, 137.8, 5.0f, 1.1f)
    }

    fun focusCurrentCity() {
        moveCamera(st.city.lat, st.city.lon, 8.0f, 3.6f)
    }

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

    LaunchedEffect(mode, selectedQuake?.id) {
        if (mode == DisasterMapMode.QUAKE) {
            val q = selectedQuake
            if (q?.lat != null && q.lon != null) {
                moveCamera(q.lat, q.lon, 7.0f, 2.8f)
            } else {
                focusJapan()
            }
        } else {
            focusJapan()
        }
    }

    val regionPoints: List<List<List<LatLng>>> = remember(polygons) {
        polygons.map { p -> p.rings.map { ring -> ring.map { LatLng(it.first, it.second) } } }
    }
    val polyByCode = remember(polygons) { polygons.associateBy { it.code } }
    val activeTsunami = remember(bundle.tsunamis) { bundle.tsunamis.firstOrNull { it.isActive } }

    BottomSheetScaffold(
        modifier = modifier.fillMaxSize().padding(bottom = bottomInset),
        scaffoldState = scaffoldState,
        sheetPeekHeight = 168.dp,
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
                warningFilter = warningFilter,
                onWarningFilterChange = { warningFilter = it },
                onSelectQuake = { selectedQuake = it },
                onSelectWarning = { w ->
                    val code = w.class10Codes.firstOrNull()
                    selectedClass10 = code
                    val poly = code?.let { polyByCode[it] }
                    when {
                        poly != null -> moveCamera(poly.centerLat, poly.centerLon, 7.2f, 3.2f)
                        w.lat != null && w.lon != null -> moveCamera(w.lat, w.lon, 7.0f, 3.0f)
                    }
                },
            )
        },
    ) { _ ->
        Box(Modifier.fillMaxSize()) {
            if (!hasGoogleMaps) {
                // Google Maps APIキー不要でフル動作する高解像度・気象庁公式ベクター日本地図
                JapanDisasterVectorMap(
                    polygons = polygons,
                    polyLoading = polyLoading,
                    isQuake = isQuake,
                    bundle = bundle,
                    quakeDetail = quakeDetail,
                    selectedQuake = selectedQuake,
                    selectedClass10 = selectedClass10,
                    severeOnly = warningFilter == WarningFilterMode.SEVERE,
                    city = st.city,
                    centerLat = vecCenterLat,
                    centerLon = vecCenterLon,
                    zoom = vecZoom,
                    onTransform = { dLat, dLon, zoomMul ->
                        vecZoom = (vecZoom * zoomMul).coerceIn(0.85f, 8.0f)
                        vecCenterLat = (vecCenterLat + dLat).coerceIn(22.0f, 47.0f)
                        vecCenterLon = (vecCenterLon + dLon).coerceIn(122.0f, 150.0f)
                    },
                    onSelectRegion = { code ->
                        selectedClass10 = code
                    },
                    modifier = Modifier.fillMaxSize(),
                )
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
                    mapColorScheme = ComposeMapColorScheme.FOLLOW_SYSTEM,
                    contentPadding = PaddingValues(top = 136.dp, bottom = 180.dp),
                    contentDescription = if (isQuake) "地震マップ" else "気象警報・注意報マップ",
                ) {
                    if (!polyLoading) {
                        polygons.forEachIndexed { pIdx, p ->
                            val activeFill = activeRegionFillColor(
                                p.code, isQuake, bundle, quakeDetail,
                                severeOnly = warningFilter == WarningFilterMode.SEVERE,
                            )
                            val fill = activeFill ?: Color(0x0A64748B)
                            val selected = !isQuake && p.code == selectedClass10
                            regionPoints[pIdx].forEachIndexed { rIdx, pts ->
                                key(p.code, rIdx) {
                                    Polygon(
                                        points = pts,
                                        clickable = !isQuake,
                                        fillColor = fill,
                                        strokeColor = when {
                                            selected -> Color(0xFF06B6D4)
                                            activeFill != null -> Color(0x99334155)
                                            else -> Color(0x4464748B)
                                        },
                                        strokeWidth = if (selected) 3.5f else if (activeFill != null) 1.5f else 0.8f,
                                        zIndex = if (selected) 2f else if (activeFill != null) 1f else 0f,
                                        onClick = { selectedClass10 = p.code },
                                    )
                                }
                            }
                        }
                    }
                    // 現在地マーカー
                    Circle(
                        center = LatLng(st.city.lat, st.city.lon),
                        radius = 12000.0,
                        fillColor = Color(0x443B82F6),
                        strokeColor = Color(0xFF2563EB),
                        strokeWidth = 3f,
                        zIndex = 2.5f,
                    )
                    if (isQuake) {
                        selectedQuake?.let { q ->
                            if (q.lat != null && q.lon != null) {
                                val c = eqIntensityColor(q.maxIntensity)
                                Circle(
                                    center = LatLng(q.lat, q.lon),
                                    radius = 50000.0,
                                    fillColor = c.copy(alpha = 0.16f),
                                    strokeColor = c.copy(alpha = 0.72f),
                                    strokeWidth = 2.2f,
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

            // 上部オーバーレイ：モード切替＋現在地ステータス＋津波バナー
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ModeSelector(mode, onModeChange)
                StatusBarChip(st, bundle, onFocusCity = { focusCurrentCity() }, onRefresh = onRefresh)
                if (activeTsunami != null) {
                    ActiveTsunamiBanner(activeTsunami)
                }
            }

            // 右側：現在地・拡大・縮小・全国表示（ベクター地図／Google Maps 両対応）
            Column(
                Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.End,
            ) {
                MapCircleButton(icon = Icons.Outlined.MyLocation, desc = "現在地へ移動") {
                    focusCurrentCity()
                }
                MapCircleButton(icon = Icons.Filled.Add, desc = "拡大") {
                    vecZoom = (vecZoom * 1.4f).coerceAtMost(8.0f)
                    if (hasGoogleMaps) {
                        scope.launch { runCatching { cameraPositionState.animate(CameraUpdateFactory.zoomIn(), 250) } }
                    }
                }
                MapCircleButton(icon = Icons.Filled.Remove, desc = "縮小") {
                    vecZoom = (vecZoom / 1.4f).coerceAtLeast(0.85f)
                    if (hasGoogleMaps) {
                        scope.launch { runCatching { cameraPositionState.animate(CameraUpdateFactory.zoomOut(), 250) } }
                    }
                }
                MapCircleButton(icon = Icons.Outlined.CenterFocusWeak, desc = "全国表示に戻す") {
                    focusJapan()
                }
            }

            // 凡例（折りたたみ）
            LegendChip(
                isQuake = isQuake,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 180.dp),
            )
        }
    }
}

/* ============================ 自前ベクター日本地図 ============================ */

private fun mercatorX(lon: Double): Double = (lon + 180.0) / 360.0
private fun mercatorY(lat: Double): Double {
    val rad = Math.toRadians(lat.coerceIn(-85.0, 85.0))
    return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / Math.PI) / 2.0
}

@Composable
private fun JapanDisasterVectorMap(
    polygons: List<JmaRegionPoly>,
    polyLoading: Boolean,
    isQuake: Boolean,
    bundle: DisasterBundle,
    quakeDetail: QuakeDetail?,
    selectedQuake: QuakeItem?,
    selectedClass10: String?,
    severeOnly: Boolean,
    city: City,
    centerLat: Float,
    centerLon: Float,
    zoom: Float,
    onTransform: (dLat: Float, dLon: Float, zoomMul: Float) -> Unit,
    onSelectRegion: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = isSystemInDarkTheme()
    val oceanTop = if (dark) Color(0xFF0A1628) else Color(0xFFD6E9FA)
    val oceanBottom = if (dark) Color(0xFF102542) else Color(0xFFC2DEF7)
    val landFill = if (dark) Color(0xFF1E2D3E) else Color(0xFFF4F7FA)
    val landStroke = if (dark) Color(0xFF3A4F66) else Color(0xFF94A3B8)
    val gridColor = if (dark) Color(0x18FFFFFF) else Color(0x220F172A)

    // メルカトル正規化座標を事前計算して60fps描画
    val precomputed = remember(polygons) {
        polygons.map { poly ->
            val ringsM = poly.rings.map { ring ->
                ring.map { (lat, lon) -> mercatorX(lon).toFloat() to mercatorY(lat).toFloat() }
            }
            Triple(poly, ringsM, mercatorX(poly.centerLon).toFloat() to mercatorY(poly.centerLat).toFloat())
        }
    }

    val pulse = rememberInfiniteTransition(label = "epicenterPulse").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1700, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse",
    )

    Box(
        modifier
            .background(Brush.verticalGradient(listOf(oceanTop, oceanBottom)))
            .pointerInput(zoom) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    // 画面パン量を緯度経度移動へ変換
                    val baseSpanDeg = 18.0f / zoom
                    val dLon = (-pan.x / size.width.coerceAtLeast(1)) * baseSpanDeg
                    val dLat = (pan.y / size.height.coerceAtLeast(1)) * baseSpanDeg * 0.85f
                    onTransform(dLat, dLon, gestureZoom)
                }
            }
            .pointerInput(precomputed, centerLat, centerLon, zoom) {
                detectTapGestures { tapOffset ->
                    if (precomputed.isEmpty()) return@detectTapGestures
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val baseScale = min(w, h) * 14.5f * zoom
                    val cx = mercatorX(centerLon.toDouble()).toFloat()
                    val cy = mercatorY(centerLat.toDouble()).toFloat()
                    val midX = w * 0.5f
                    val midY = h * 0.44f

                    // 最寄り区域を選択
                    var bestCode: String? = null
                    var bestDistSq = Float.MAX_VALUE
                    for ((poly, _, cM) in precomputed) {
                        val sx = midX + (cM.first - cx) * baseScale
                        val sy = midY + (cM.second - cy) * baseScale
                        val dx = sx - tapOffset.x
                        val dy = sy - tapOffset.y
                        val d2 = dx * dx + dy * dy
                        if (d2 < bestDistSq) {
                            bestDistSq = d2
                            bestCode = poly.code
                        }
                    }
                    if (bestCode != null && bestDistSq < 64f * 64f) {
                        onSelectRegion(bestCode)
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val baseScale = min(w, h) * 14.5f * zoom
            val cx = mercatorX(centerLon.toDouble()).toFloat()
            val cy = mercatorY(centerLat.toDouble()).toFloat()
            val midX = w * 0.5f
            val midY = h * 0.44f

            fun toScreen(mx: Float, my: Float): Offset =
                Offset(midX + (mx - cx) * baseScale, midY + (my - cy) * baseScale)

            // 緯度・経度グリッド
            for (latDeg in 24..46 step 4) {
                val y = toScreen(cx, mercatorY(latDeg.toDouble()).toFloat()).y
                if (y in 0f..h) drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            for (lonDeg in 124..148 step 4) {
                val x = toScreen(mercatorX(lonDeg.toDouble()).toFloat(), cy).x
                if (x in 0f..w) drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
            }

            // 全153区域ポリゴン描画
            val path = Path()
            for ((poly, ringsM, _) in precomputed) {
                val activeColor = activeRegionFillColor(poly.code, isQuake, bundle, quakeDetail, severeOnly = severeOnly)
                val fill = activeColor ?: landFill
                val isSel = !isQuake && poly.code == selectedClass10
                val stroke = when {
                    isSel -> Color(0xFF06B6D4)
                    activeColor != null -> if (dark) Color(0xAAFFFFFF) else Color(0x881E293B)
                    else -> landStroke
                }
                val strokeW = when {
                    isSel -> 3.6f
                    activeColor != null -> 1.5f
                    else -> 1.0f
                }

                for (ring in ringsM) {
                    if (ring.size < 3) continue
                    path.reset()
                    val p0 = toScreen(ring[0].first, ring[0].second)
                    path.moveTo(p0.x, p0.y)
                    for (i in 1 until ring.size) {
                        val pt = toScreen(ring[i].first, ring[i].second)
                        path.lineTo(pt.x, pt.y)
                    }
                    path.close()
                    drawPath(path, color = fill)
                    drawPath(path, color = stroke, style = Stroke(width = strokeW))
                }
            }

            // 現在地（選択市区町村）マーカー
            val cityPt = toScreen(mercatorX(city.lon).toFloat(), mercatorY(city.lat).toFloat())
            drawCircle(Color(0x403B82F6), radius = 20f, center = cityPt)
            drawCircle(Color.White, radius = 9f, center = cityPt)
            drawCircle(Color(0xFF2563EB), radius = 6f, center = cityPt)

            // 地震モード：パルス波紋付き赤い「×」震源マーカー
            if (isQuake && selectedQuake?.lat != null && selectedQuake.lon != null) {
                val qPt = toScreen(mercatorX(selectedQuake.lon).toFloat(), mercatorY(selectedQuake.lat).toFloat())
                val qCol = eqIntensityColor(selectedQuake.maxIntensity)
                val pVal = pulse.value
                drawCircle(
                    color = qCol.copy(alpha = (1f - pVal) * 0.65f),
                    radius = 16f + pVal * 54f,
                    center = qPt,
                    style = Stroke(width = 3f),
                )
                drawCircle(
                    color = qCol.copy(alpha = 0.16f),
                    radius = 34f,
                    center = qPt,
                )
                val r = 13f
                drawLine(Color.White, Offset(qPt.x - r, qPt.y - r), Offset(qPt.x + r, qPt.y + r), strokeWidth = 8f, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(qPt.x + r, qPt.y - r), Offset(qPt.x - r, qPt.y + r), strokeWidth = 8f, cap = StrokeCap.Round)
                drawLine(Color(0xFFFF2800), Offset(qPt.x - r, qPt.y - r), Offset(qPt.x + r, qPt.y + r), strokeWidth = 4.5f, cap = StrokeCap.Round)
                drawLine(Color(0xFFFF2800), Offset(qPt.x + r, qPt.y - r), Offset(qPt.x - r, qPt.y + r), strokeWidth = 4.5f, cap = StrokeCap.Round)
            }
        }

        if (polyLoading) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                shadowElevation = 3.dp,
                modifier = Modifier.align(Alignment.Center),
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("全国区域地図を読み込み中…", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

private fun activeRegionFillColor(
    code: String,
    isQuake: Boolean,
    bundle: DisasterBundle,
    quakeDetail: QuakeDetail?,
    severeOnly: Boolean = false,
): Color? = if (isQuake) {
    quakeDetail?.areaIntensities?.get(code)?.let { eqIntensityColor(it).copy(alpha = 0.84f) }
} else {
    bundle.warningsByClass10[code]?.let { cw ->
        if (severeOnly && cw.maxLevel < 3) null else jmaWarningColor(cw.maxLevel).copy(alpha = 0.84f)
    }
}

/* ================================ オーバーレイ ================================ */

@Composable
private fun ModeSelector(mode: DisasterMapMode, onModeChange: (DisasterMapMode) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.surface.copy(alpha = 0.92f),
        shadowElevation = 3.dp,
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
                    Text(m.label, maxLines = 1, softWrap = false, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun StatusBarChip(st: UiState, bundle: DisasterBundle, onFocusCity: () -> Unit, onRefresh: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ex = st.extras.data
    val alerts = ex?.alerts.orEmpty()
    val updated = Instant.ofEpochMilli(bundle.fetchedAt).atZone(JST).format(HHMM)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cs.surface.copy(alpha = 0.92f),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onFocusCity),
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
                if (alerts.isEmpty()) "${st.city.name}：発表中の警報・注意報なし"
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
private fun ActiveTsunamiBanner(ts: TsunamiItem) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = tsunamiBannerColor(ts.level),
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Outlined.Waves, null, tint = Color.White, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text("${ts.title} 発表中", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.ExtraBold, color = Color.White)
                Text(
                    "${ts.epicenter} ${ts.timeText} · ${ts.kinds.firstOrNull().orEmpty()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.9f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
        AnimatedVisibility(visible = open) {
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
        Color(0xFF0C000C) to "特別警報（レベル5）",
        Color(0xFFAA00AA) to "危険警報（レベル4）",
        Color(0xFFFF2800) to "警報（レベル3）",
        Color(0xFFF2E700) to "注意報（レベル2）",
    )
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surface.copy(alpha = 0.94f),
        shape = RoundedCornerShape(14.dp),
        shadowElevation = 3.dp,
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            rows.forEach { (col, label) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(11.dp).clip(RoundedCornerShape(3.dp)).background(col).border(0.5.dp, cs.outlineVariant, RoundedCornerShape(3.dp)))
                    Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurface, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun EqLegendOverlay(modifier: Modifier = Modifier) {
    val items = listOf("1", "2", "3", "4", "5弱", "5強", "6弱", "6強", "7")
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surface.copy(alpha = 0.94f),
        shape = RoundedCornerShape(14.dp),
        shadowElevation = 3.dp,
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("震度階級", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, fontWeight = FontWeight.Bold)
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
    warningFilter: WarningFilterMode,
    onWarningFilterChange: (WarningFilterMode) -> Unit,
    onSelectQuake: (QuakeItem) -> Unit,
    onSelectWarning: (PrefWarning) -> Unit,
) {
    val isQuake = mode == DisasterMapMode.QUAKE
    val filteredWarnings = remember(bundle.warnings, warningFilter, st.city) {
        when (warningFilter) {
            WarningFilterMode.ALL -> bundle.warnings
            WarningFilterMode.SEVERE -> bundle.warnings.filter { it.maxLevel >= 3 }
            WarningFilterMode.NEARBY -> bundle.warnings.filter { w ->
                w.areaName.contains(st.city.name) ||
                    (w.lat != null && w.lon != null &&
                        DisasterRepository.distanceKm(st.city.lat, st.city.lon, w.lat, w.lon) <= 180)
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            if (isQuake) {
                val q = selectedQuake
                if (q != null) {
                    QuakeSheetHeader(q, st.city, quakeDetail, detailLoading)
                } else {
                    EmptyInfoCard("最近の地震情報はありません")
                }
            } else {
                WarningSheetHeader(st, bundle, warningFilter, onWarningFilterChange, filteredWarnings.size)
            }
        }

        if (isQuake) {
            item { TsunamiStatusCard(bundle.tsunamis) }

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
                    QuakeHistoryRow(q, st.city, selected = q.id == selectedQuake?.id) { onSelectQuake(q) }
                }
            }
        } else {
            if (filteredWarnings.isEmpty()) {
                item {
                    EmptyInfoCard(
                        if (warningFilter == WarningFilterMode.ALL) "現在、全国に発表中の警報・注意報はありません"
                        else "該当する地域の発表はありません",
                    )
                }
            } else {
                items(filteredWarnings, key = { it.areaName }) { w ->
                    WarningAreaRow(
                        w = w,
                        city = st.city,
                        selected = selectedClass10 != null && w.class10Codes.contains(selectedClass10),
                    ) { onSelectWarning(w) }
                }
            }
        }
    }
}

@Composable
private fun QuakeSheetHeader(q: QuakeItem, city: City, detail: QuakeDetail?, loading: Boolean) {
    val cs = MaterialTheme.colorScheme
    val intensityCol = eqIntensityColor(q.maxIntensity)
    val tsunami = detail?.tsunamiText
    val tsunamiSafe = tsunami != null && tsunami.contains("心配はありません")
    val dist = if (q.lat != null && q.lon != null) {
        DisasterRepository.distanceKm(city.lat, city.lon, q.lat, q.lon)
    } else null

    Surface(
        color = cs.surfaceContainerLow,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.2.dp, intensityCol.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IntensityBadge(q.maxIntensity, size = 54.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        q.epicenter,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(q.timeText, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        Text("M${q.magnitude}", color = cs.primary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        q.depthKm?.let {
                            Text("深さ${it}km", color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    }
                    if (dist != null) {
                        Text(
                            "${city.name}から約 $dist km",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold,
                        )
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
                    color = if (tsunamiSafe) Color(0xFF16A34A).copy(alpha = 0.14f) else cs.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        tsunami,
                        color = if (tsunamiSafe) Color(0xFF15803D) else cs.onErrorContainer,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TsunamiStatusCard(tsunamis: List<TsunamiItem>) {
    val cs = MaterialTheme.colorScheme
    val active = tsunamis.firstOrNull { it.isActive }
    if (active != null) {
        ActiveTsunamiBanner(active)
    } else {
        val latest = tsunamis.firstOrNull()
        Surface(
            color = cs.surfaceContainerLow,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(30.dp).clip(CircleShape).background(Color(0xFF0D9488).copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Waves, null, tint = Color(0xFF0D9488), modifier = Modifier.size(18.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("現在、発表中の津波警報・注意報はありません", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    if (latest != null) {
                        Text(
                            "直近履歴：${latest.timeText} ${latest.epicenter}（${latest.title}）",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WarningSheetHeader(
    st: UiState,
    bundle: DisasterBundle,
    filter: WarningFilterMode,
    onFilterChange: (WarningFilterMode) -> Unit,
    filteredCount: Int,
) {
    val cs = MaterialTheme.colorScheme
    val alerts = st.extras.data?.alerts.orEmpty()
    val updated = Instant.ofEpochMilli(bundle.fetchedAt).atZone(JST).format(HHMM)
    val spCount = bundle.warnings.count { it.maxLevel >= 5 }
    val warnCount = bundle.warnings.count { it.maxLevel in 3..4 }
    val advCount = bundle.warnings.count { it.maxLevel == 2 }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 現在地の防災ステータスカード
        Surface(
            color = cs.surfaceContainerLow,
            shape = RoundedCornerShape(18.dp),
            border = if (alerts.isNotEmpty()) BorderStroke(1.dp, jmaWarningColor(alerts.maxOf { it.level }).copy(alpha = 0.6f)) else null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        if (alerts.isEmpty()) Icons.Outlined.Shield else Icons.Outlined.WarningAmber,
                        null,
                        tint = if (alerts.isEmpty()) Color(0xFF16A34A) else jmaWarningColor(alerts.maxOf { it.level }),
                        modifier = Modifier.size(20.dp),
                    )
                    Text("${st.city.name}の防災ステータス", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("$updated 更新", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
                if (alerts.isEmpty()) {
                    Text("現在、警報・注意報は発表されていません。", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                } else {
                    WarningChips(alerts)
                }
            }
        }

        // 全国KPIサマリー（特別警報 / 警報 / 注意報）
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WarningKpiBox("特別警報", spCount, Color(0xFF9333EA), Modifier.weight(1f))
            WarningKpiBox("警報", warnCount, Color(0xFFEF4444), Modifier.weight(1f))
            WarningKpiBox("注意報", advCount, Color(0xFFEAB308), Modifier.weight(1f))
        }

        // フィルタチップ
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WarningFilterMode.entries.forEach { m ->
                FilterChip(
                    selected = filter == m,
                    onClick = { onFilterChange(m) },
                    label = { Text(m.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                )
            }
            Spacer(Modifier.weight(1f))
            Text("${filteredCount}地域", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun WarningKpiBox(title: String, count: Int, accent: Color, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = if (count > 0) accent.copy(alpha = 0.12f) else cs.surfaceContainerLow,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier,
    ) {
        Column(
            Modifier.padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            Text(
                "$count",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = if (count > 0) accent else cs.onSurfaceVariant,
            )
        }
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
                    p.cities.take(10).joinToString("・") { "${it.name}(${DisasterRepository.formatIntensityLabel(it.maxInt)})" },
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun QuakeHistoryRow(q: QuakeItem, city: City, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val intensityColor = eqIntensityColor(q.maxIntensity)
    val dist = if (q.lat != null && q.lon != null) {
        DisasterRepository.distanceKm(city.lat, city.lon, q.lat, q.lon)
    } else null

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
                    dist?.let {
                        Text("約${it}km", color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun WarningAreaRow(w: PrefWarning, city: City, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val lvlColor = jmaWarningColor(w.maxLevel)
    val dist = if (w.lat != null && w.lon != null) {
        DisasterRepository.distanceKm(city.lat, city.lon, w.lat, w.lon)
    } else null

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
                    .padding(top = 2.dp)
                    .width(5.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(lvlColor),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(w.areaName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    dist?.let {
                        Text("約${it}km", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                }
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
