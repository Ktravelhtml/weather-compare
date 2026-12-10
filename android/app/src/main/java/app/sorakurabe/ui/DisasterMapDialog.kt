@file:OptIn(ExperimentalMaterial3Api::class)

package app.sorakurabe.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.sorakurabe.data.DisasterBundle
import app.sorakurabe.data.DisasterRepository
import app.sorakurabe.data.PrefWarning
import app.sorakurabe.data.QuakeItem
import app.sorakurabe.data.TileCache
import app.sorakurabe.data.TileMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

enum class DisasterMapMode(val label: String) {
    QUAKE("地震マップ"),
    WARNING("全国の警報マップ"),
}

private object DisasterTileCache {
    private val cache = object : LruCache<String, ImageBitmap>(20 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    fun peek(url: String): ImageBitmap? = cache.get(url)
    suspend fun get(url: String): ImageBitmap? {
        cache.get(url)?.let { return it }
        val bytes = runCatching { TileCache.get(url) }.getOrNull() ?: return null
        return withContext(Dispatchers.Default) {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }?.also { cache.put(url, it) }
    }
}

@Composable
fun DisasterMapDialog(
    bundle: DisasterBundle,
    initialMode: DisasterMapMode = DisasterMapMode.QUAKE,
    onClose: () -> Unit,
) {
    val uri = LocalUriHandler.current
    val cs = MaterialTheme.colorScheme
    var mode by remember { mutableStateOf(initialMode) }
    var selectedQuake by remember { mutableStateOf(bundle.quakes.firstOrNull()) }
    var selectedWarning by remember { mutableStateOf(bundle.warnings.firstOrNull()) }

    val initLat = if (mode == DisasterMapMode.QUAKE) selectedQuake?.lat ?: 36.2 else 36.5
    val initLon = if (mode == DisasterMapMode.QUAKE) selectedQuake?.lon ?: 137.5 else 137.5
    var centerWorldX by remember { mutableDoubleStateOf(TileMath.x(initLon, 0)) }
    var centerWorldY by remember { mutableDoubleStateOf(TileMath.y(initLat, 0)) }
    var zoomFloat by remember { mutableFloatStateOf(if (mode == DisasterMapMode.QUAKE && selectedQuake?.lat != null) 7.2f else 5.2f) }

    fun focusOn(lat: Double?, lon: Double?, z: Float) {
        if (lat == null || lon == null) return
        centerWorldX = TileMath.x(lon, 0)
        centerWorldY = TileMath.y(lat, 0)
        zoomFloat = z
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BackHandler(onBack = onClose)
        Surface(Modifier.fillMaxSize()) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(onClick = onClose) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "閉じる")
                            }
                        },
                        title = { Text("地震・警報マップ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) },
                        actions = {
                            TextButton(onClick = {
                                uri.openUri(if (mode == DisasterMapMode.QUAKE) DisasterRepository.YAHOO_QUAKE_URL else DisasterRepository.YAHOO_WARN_URL)
                            }) { Text("Yahoo!災害 ↗") }
                        },
                    )
                },
            ) { pad ->
                Column(Modifier.padding(pad).fillMaxSize()) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        DisasterMapMode.entries.forEachIndexed { i, m ->
                            SegmentedButton(
                                selected = mode == m,
                                onClick = {
                                    mode = m
                                    if (m == DisasterMapMode.QUAKE) {
                                        focusOn(selectedQuake?.lat ?: 36.2, selectedQuake?.lon ?: 137.5, 7.0f)
                                    } else {
                                        focusOn(36.5, 137.5, 5.2f)
                                    }
                                },
                                shape = SegmentedButtonDefaults.itemShape(i, DisasterMapMode.entries.size),
                            ) { Text(m.label) }
                        }
                    }

                    // インタラクティブ日本地図
                    DisasterInteractiveMap(
                        mode = mode,
                        quakes = bundle.quakes,
                        warnings = bundle.warnings,
                        selectedQuake = selectedQuake,
                        selectedWarning = selectedWarning,
                        centerWorldX = centerWorldX,
                        centerWorldY = centerWorldY,
                        zoomFloat = zoomFloat,
                        onTransform = { nx, ny, nz ->
                            centerWorldX = nx
                            centerWorldY = ny
                            zoomFloat = nz
                        },
                        onSelectQuake = { q -> selectedQuake = q; focusOn(q.lat, q.lon, 7.5f) },
                        onSelectWarning = { w -> selectedWarning = w; focusOn(w.lat, w.lon, 7.0f) },
                        modifier = Modifier.fillMaxWidth().height(290.dp).padding(horizontal = 12.dp),
                    )

                    Spacer(Modifier.height(8.dp))

                    // 下部の直近一覧（タップで地図が該当震源・地域へ移動）
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (mode == DisasterMapMode.QUAKE) {
                            items(bundle.quakes, key = { it.id }) { q ->
                                val isSel = q.id == selectedQuake?.id
                                ElevatedCard(
                                    Modifier
                                        .fillMaxWidth()
                                        .then(if (isSel) Modifier.border(2.dp, cs.primary, RoundedCornerShape(12.dp)) else Modifier)
                                        .clickable {
                                            selectedQuake = q
                                            focusOn(q.lat, q.lon, 7.5f)
                                        },
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        QuakeIntensityChip(q.maxIntensity)
                                        Column(Modifier.weight(1f)) {
                                            Text(q.epicenter, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                            val depthStr = q.depthKm?.let { " · 深さ約${it}km" } ?: ""
                                            Text("${q.timeText} · M${q.magnitude}$depthStr", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        } else {
                            if (bundle.warnings.isEmpty()) {
                                item {
                                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                        Text("現在、発表中の警報・注意報はありません", color = cs.onSurfaceVariant)
                                    }
                                }
                            } else {
                                items(bundle.warnings, key = { it.areaName }) { pref ->
                                    val isSel = pref.areaName == selectedWarning?.areaName
                                    val levelColor = warningColor(pref.maxLevel)
                                    ElevatedCard(
                                        Modifier
                                            .fillMaxWidth()
                                            .then(if (isSel) Modifier.border(2.dp, levelColor, RoundedCornerShape(12.dp)) else Modifier)
                                            .clickable {
                                                selectedWarning = pref
                                                focusOn(pref.lat, pref.lon, 7.0f)
                                            },
                                    ) {
                                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(pref.areaName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                            Text(pref.alerts.joinToString("・") { it.name }, style = MaterialTheme.typography.bodySmall, color = levelColor)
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

private fun quakeColor(intensity: String): Color = when {
    intensity.startsWith("6") || intensity.startsWith("7") -> Color(0xFFB71C1C)
    intensity.startsWith("5") -> Color(0xFFD84315)
    intensity.startsWith("4") -> Color(0xFFEF6C00)
    intensity.startsWith("3") -> Color(0xFFF9A825)
    else -> Color(0xFF1565C0)
}

private fun warningColor(level: Int): Color = when {
    level >= 5 -> Color(0xFF6A1B9A)
    level >= 3 -> Color(0xFFC62828)
    else -> Color(0xFFEF6C00)
}

@Composable
private fun QuakeIntensityChip(intensity: String) {
    Surface(color = quakeColor(intensity), shape = RoundedCornerShape(8.dp)) {
        Text(
            "震度$intensity",
            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = Color.White,
        )
    }
}

@Composable
private fun DisasterInteractiveMap(
    mode: DisasterMapMode,
    quakes: List<QuakeItem>,
    warnings: List<PrefWarning>,
    selectedQuake: QuakeItem?,
    selectedWarning: PrefWarning?,
    centerWorldX: Double,
    centerWorldY: Double,
    zoomFloat: Float,
    onTransform: (Double, Double, Float) -> Unit,
    onSelectQuake: (QuakeItem) -> Unit,
    onSelectWarning: (PrefWarning) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val baseTileDp = 176.dp
    val z = floor(zoomFloat).toInt().coerceIn(5, 11)
    val scale = 2.0.pow((zoomFloat - z).toDouble()).toFloat()

    BoxWithConstraints(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFFE3ECF5))
            .pointerInput(Unit) {
                val baseTilePx = with(density) { baseTileDp.toPx() }
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    val nextZoom = (zoomFloat + (ln(gestureZoom.toDouble()) / ln(2.0)).toFloat()).coerceIn(5.0f, 11.0f)
                    val worldPx = baseTilePx * 2.0.pow(nextZoom.toDouble())
                    val nx = (centerWorldX - pan.x / worldPx).coerceIn(0.65, 0.96)
                    val ny = (centerWorldY - pan.y / worldPx).coerceIn(0.25, 0.55)
                    onTransform(nx, ny, nextZoom)
                }
            }
    ) {
        val baseTilePx = with(density) { baseTileDp.toPx() }
        val effTilePx = baseTilePx * scale
        val effTileDp = with(density) { effTilePx.toDp() }
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val nTiles = 1 shl z
        val left = centerWorldX * nTiles * effTilePx - wPx / 2.0
        val top = centerWorldY * nTiles * effTilePx - hPx / 2.0
        val xs = floor(left / effTilePx).toInt()..floor((left + wPx) / effTilePx).toInt()
        val ys = floor(top / effTilePx).toInt()..floor((top + hPx) / effTilePx).toInt()

        xs.forEach { x ->
            ys.forEach { y ->
                val off = IntOffset((x * effTilePx - left).roundToInt(), (y * effTilePx - top).roundToInt())
                val url = "https://cyberjapandata.gsi.go.jp/xyz/pale/$z/$x/$y.png"
                key(z, x, y) {
                    var bmp by remember { mutableStateOf(DisasterTileCache.peek(url)) }
                    LaunchedEffect(url) { bmp = DisasterTileCache.get(url) }
                    bmp?.let {
                        Image(it, null, Modifier.offset { off }.size(effTileDp), contentScale = ContentScale.FillBounds)
                    }
                }
            }
        }

        if (mode == DisasterMapMode.QUAKE) {
            // 選択震源の同心円リング
            selectedQuake?.let { q ->
                if (q.lat != null && q.lon != null) {
                    val px = (TileMath.x(q.lon, 0) * nTiles * effTilePx - left).toFloat()
                    val py = (TileMath.y(q.lat, 0) * nTiles * effTilePx - top).toFloat()
                    val col = quakeColor(q.maxIntensity)
                    Canvas(Modifier.fillMaxSize()) {
                        drawCircle(col.copy(alpha = 0.14f), radius = 48.dp.toPx(), center = Offset(px, py))
                        drawCircle(col.copy(alpha = 0.35f), radius = 48.dp.toPx(), center = Offset(px, py), style = Stroke(2.dp.toPx()))
                        drawCircle(col.copy(alpha = 0.25f), radius = 24.dp.toPx(), center = Offset(px, py))
                    }
                }
            }
            // 直近の震源ピン
            quakes.reversed().forEach { q ->
                if (q.lat != null && q.lon != null) {
                    val px = (TileMath.x(q.lon, 0) * nTiles * effTilePx - left).roundToInt()
                    val py = (TileMath.y(q.lat, 0) * nTiles * effTilePx - top).roundToInt()
                    val isSel = q.id == selectedQuake?.id
                    val sizeDp = if (isSel) 26.dp else 18.dp
                    val half = with(density) { (sizeDp / 2).toPx().roundToInt() }
                    Box(
                        Modifier
                            .offset { IntOffset(px - half, py - half) }
                            .size(sizeDp)
                            .clip(CircleShape)
                            .background(quakeColor(q.maxIntensity))
                            .border(2.dp, Color.White, CircleShape)
                            .clickable { onSelectQuake(q) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(q.maxIntensity, style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            // 全国各地の警報ピン
            warnings.forEach { pref ->
                if (pref.lat != null && pref.lon != null) {
                    val px = (TileMath.x(pref.lon, 0) * nTiles * effTilePx - left).roundToInt()
                    val py = (TileMath.y(pref.lat, 0) * nTiles * effTilePx - top).roundToInt()
                    val isSel = pref.areaName == selectedWarning?.areaName
                    val sizeDp = if (isSel) 24.dp else 16.dp
                    val half = with(density) { (sizeDp / 2).toPx().roundToInt() }
                    Box(
                        Modifier
                            .offset { IntOffset(px - half, py - half) }
                            .size(sizeDp)
                            .clip(CircleShape)
                            .background(warningColor(pref.maxLevel))
                            .border(2.dp, Color.White, CircleShape)
                            .clickable { onSelectWarning(pref) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("${pref.alerts.size}", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 右下ズームボタン
        Column(
            Modifier.align(Alignment.BottomEnd).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilledTonalIconButton(
                onClick = { onTransform(centerWorldX, centerWorldY, (zoomFloat + 1f).coerceAtMost(11f)) },
                modifier = Modifier.size(34.dp),
            ) { Icon(Icons.Filled.Add, "拡大", Modifier.size(16.dp)) }
            FilledTonalIconButton(
                onClick = { onTransform(centerWorldX, centerWorldY, (zoomFloat - 1f).coerceAtLeast(5f)) },
                modifier = Modifier.size(34.dp),
            ) { Icon(Icons.Filled.Remove, "縮小", Modifier.size(16.dp)) }
        }
    }
}
