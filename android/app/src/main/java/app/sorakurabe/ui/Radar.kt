@file:OptIn(ExperimentalMaterial3Api::class)

package app.sorakurabe.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Umbrella
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.sorakurabe.data.City
import app.sorakurabe.data.Nowcast
import app.sorakurabe.data.RadarFrame
import app.sorakurabe.data.RainLevel
import app.sorakurabe.data.RainPoint
import app.sorakurabe.data.TileCache
import app.sorakurabe.data.TileMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.roundToInt

/* ================================ 雨雲 ================================ */

private val TILE = 176.dp
private const val GSI = "https://cyberjapandata.gsi.go.jp/xyz/pale"

private enum class Zoom(val z: Int, val label: String) { WIDE(6, "広域"), REGION(8, "地方"), LOCAL(10, "周辺") }

private fun levelColor(l: RainLevel) = Color(0xFF000000 or l.rgb.toLong())

private fun rainName(mmh: Double) = when {
    mmh < 1 -> "ごく弱い雨"
    mmh < 5 -> "弱い雨"
    mmh < 10 -> "雨"
    mmh < 20 -> "やや強い雨"
    mmh < 30 -> "強い雨"
    mmh < 50 -> "激しい雨"
    mmh < 80 -> "非常に激しい雨"
    else -> "猛烈な雨"
}

@Composable
fun RadarTab(n: Nowcast, city: City) {
    var index by rememberSaveable(n.fetchedAt) { mutableIntStateOf(n.nowIndex) }
    var playing by remember { mutableStateOf(false) }
    var zoom by rememberSaveable { mutableStateOf(Zoom.REGION) }
    val uri = LocalUriHandler.current

    LaunchedEffect(playing) {
        while (playing) {
            delay(550)
            index = if (index >= n.frames.lastIndex) 0 else index + 1
            if (index == n.nowIndex) delay(700) // 「現在」で少し止める
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { NowcastSummary(n) }
        item {
            ElevatedCard {
                RadarMap(n, index, city, zoom) { nextZoom -> zoom = nextZoom }
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton(onClick = { playing = !playing }) {
                        Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "停止" else "再生")
                    }
                    Spacer(Modifier.width(8.dp))
                    Slider(
                        value = index.toFloat(),
                        onValueChange = { playing = false; index = it.roundToInt() },
                        valueRange = 0f..n.frames.lastIndex.toFloat(),
                        modifier = Modifier.weight(1f),
                    )
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 4.dp)) {
                    Zoom.entries.forEachIndexed { i, z ->
                        SegmentedButton(
                            selected = zoom == z,
                            onClick = { zoom = z },
                            shape = SegmentedButtonDefaults.itemShape(i, Zoom.entries.size),
                        ) { Text(z.label) }
                    }
                }
            }
        }
        item { SectionTitle("5分ごとの雨", "${city.name}・前後1時間") }
        item {
            ElevatedCard {
                RainChart(n.points, n.nowIndex, index) { playing = false; index = it }
                Legend(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp))
            }
        }
        item { SectionTitle("出典") }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                ListItem(
                    headlineContent = { Text("気象庁 高解像度降水ナウキャスト") },
                    supportingContent = { Text("5分ごとの実況と60分先までの予報") },
                    trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, "元のページを開く") },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { uri.openUri("https://www.jma.go.jp/bosai/nowc/") },
                )
                ListItem(
                    headlineContent = { Text("地図：地理院タイル（淡色地図）") },
                    supportingContent = { Text("国土地理院") },
                    trailingContent = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, "元のページを開く") },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { uri.openUri("https://maps.gsi.go.jp/development/ichiran.html") },
                )
            }
        }
    }
}

/** いちばん上：この1時間で雨が降るかどうか */
/** この1時間の雨の見通し（見出し・補足・雨が絡むか） */
internal fun nowcastHeadline(n: Nowcast): Triple<String, String, Boolean> {
    val now = n.points.getOrNull(n.nowIndex)?.mmh ?: 0.0
    val ahead = n.points.drop(n.nowIndex + 1)
    val maxAhead = ahead.maxOfOrNull { it.mmh ?: 0.0 } ?: 0.0
    val (title, detail) = if (now > 0) {
        val stop = ahead.firstOrNull { (it.mmh ?: 0.0) <= 0.0 }
        "${rainName(now)}が降っています" to (stop?.let { "${it.time.format(HHMM)}ごろ止む見込み" } ?: "この先1時間は降り続く見込み")
    } else {
        val start = ahead.firstOrNull { (it.mmh ?: 0.0) > 0.0 }
        if (start == null) "1時間以内に雨は降らない見込み" to "${n.frames.last().time.format(HHMM)}までの予報"
        else "${start.time.format(HHMM)}ごろから${rainName(maxAhead)}" to "降り始めまで約${java.time.Duration.between(n.points[n.nowIndex].time, start.time).toMinutes()}分"
    }
    return Triple(title, detail, now > 0 || maxAhead > 0)
}

@Composable
private fun NowcastSummary(n: Nowcast) {
    val cs = MaterialTheme.colorScheme
    val (title, detail, rainy) = nowcastHeadline(n)
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = if (rainy) cs.secondaryContainer else cs.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(if (rainy) cs.primary else cs.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (rainy) Icons.Outlined.Umbrella else Icons.Outlined.CheckCircle, null,
                    tint = if (rainy) cs.onPrimary else cs.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
        }
    }
}

/* ---------------- 地図 ---------------- */

/** デコード済みタイル。PNG のバイト列は TileCache が持つ */
private object TileBitmaps {
    private val cache = object : LruCache<String, ImageBitmap>(40 * 1024 * 1024) {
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

    /** 気象庁ナウキャスト用：偶数ズーム (4,6,8,10) 以外は親タイルから切り出して拡大する */
    suspend fun getJmaOverscaled(frame: RadarFrame, z: Int, x: Int, y: Int): ImageBitmap? {
        val nativeZ = when {
            z >= 10 -> 10
            z >= 8 -> 8
            z >= 6 -> 6
            else -> 4
        }
        if (z == nativeZ) return get(frame.tileUrl(z, x, y))

        val cacheKey = "crop:${frame.tileUrl(z, x, y)}"
        cache.get(cacheKey)?.let { return it }

        val dz = z - nativeZ
        val px = x shr dz
        val py = y shr dz
        val parentUrl = frame.tileUrl(nativeZ, px, py)
        val bytes = runCatching { TileCache.get(parentUrl) }.getOrNull() ?: return null
        return withContext(Dispatchers.Default) {
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
            val div = 1 shl dz
            val lx = x - (px shl dz)
            val ly = y - (py shl dz)
            val cw = (raw.width / div).coerceAtLeast(1)
            val ch = (raw.height / div).coerceAtLeast(1)
            val sx = (lx * cw).coerceIn(0, (raw.width - cw).coerceAtLeast(0))
            val sy = (ly * ch).coerceIn(0, (raw.height - ch).coerceAtLeast(0))
            Bitmap.createBitmap(raw, sx, sy, cw, ch).asImageBitmap()
        }?.also { cache.put(cacheKey, it) }
    }
}

/** 濃色テーマ用：淡色地図をグレーにしてから反転し、暗い地図にする */
private val DARK_MAP = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -0.24f, -0.47f, -0.09f, 0f, 228f,
            -0.24f, -0.47f, -0.09f, 0f, 232f,
            -0.22f, -0.43f, -0.08f, 0f, 236f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
)

@Composable
private fun RadarMap(n: Nowcast, index: Int, city: City, zoomPreset: Zoom, onZoomPreset: (Zoom) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val dark = LocalWx.current.dark
    val frame = n.frames[index.coerceIn(0, n.frames.lastIndex)]
    val density = LocalDensity.current

    val cityWorldX = remember(city.lon) { TileMath.x(city.lon, 0) }
    val cityWorldY = remember(city.lat) { TileMath.y(city.lat, 0) }
    var centerWorldX by remember(city.id) { mutableDoubleStateOf(cityWorldX) }
    var centerWorldY by remember(city.id) { mutableDoubleStateOf(cityWorldY) }
    var zoomFloat by remember(city.id) { mutableFloatStateOf(zoomPreset.z.toFloat()) }

    LaunchedEffect(zoomPreset) {
        if (abs(zoomFloat - zoomPreset.z) >= 0.9f) {
            zoomFloat = zoomPreset.z.toFloat()
        }
    }

    val z = floor(zoomFloat).toInt().coerceIn(5, 13)
    val scale = 2.0.pow((zoomFloat - z).toDouble()).toFloat()
    val isPanned = abs(centerWorldX - cityWorldX) > 0.0005 || abs(centerWorldY - cityWorldY) > 0.0005

    BoxWithConstraints(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
            .background(if (dark) Color(0xFF1C2026) else Color(0xFFEFF1F3))
            .pointerInput(city.id) {
                val baseTilePx = with(density) { TILE.toPx() }
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    val nextZoom = (zoomFloat + (ln(gestureZoom.toDouble()) / ln(2.0)).toFloat()).coerceIn(5.0f, 13.0f)
                    val worldPx = baseTilePx * 2.0.pow(nextZoom.toDouble())
                    centerWorldX = (centerWorldX - pan.x / worldPx).coerceIn(0.05, 0.95)
                    centerWorldY = (centerWorldY - pan.y / worldPx).coerceIn(0.05, 0.95)
                    zoomFloat = nextZoom
                }
            }
    ) {
        val baseTilePx = with(density) { TILE.toPx() }
        val effTilePx = baseTilePx * scale
        val effTileDp = with(density) { effTilePx.toDp() }
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val nTiles = 1 shl z
        val left = centerWorldX * nTiles * effTilePx - wPx / 2.0
        val top = centerWorldY * nTiles * effTilePx - hPx / 2.0
        val xs = floor(left / effTilePx).toInt()..floor((left + wPx) / effTilePx).toInt()
        val ys = floor(top / effTilePx).toInt()..floor((top + hPx) / effTilePx).toInt()
        val tiles = xs.flatMap { x -> ys.map { y -> x to y } }

        // 再生を滑らかにするため、現在表示領域の親偶数ズームタイルを先読み
        LaunchedEffect(n.fetchedAt, z, xs.first, ys.first) {
            val gate = Semaphore(6)
            val nativeZ = when {
                z >= 10 -> 10
                z >= 8 -> 8
                z >= 6 -> 6
                else -> 4
            }
            val dz = (z - nativeZ).coerceAtLeast(0)
            val parentTiles = tiles.map { (x, y) -> (x shr dz) to (y shr dz) }.distinct()
            n.frames.sortedBy { abs(n.frames.indexOf(it) - n.nowIndex) }.forEach { f ->
                parentTiles.forEach { (px, py) ->
                    launch { gate.withPermit { runCatching { TileCache.get(f.tileUrl(nativeZ, px, py)) } } }
                }
            }
        }

        tiles.forEach { (x, y) ->
            val off = IntOffset((x * effTilePx - left).roundToInt(), (y * effTilePx - top).roundToInt())
            key(z, x, y) {
                val m = Modifier.offset { off }.size(effTileDp)
                Tile("$GSI/$z/$x/$y.png", m, if (dark) DARK_MAP else null, 1f)
                JmaRadarTile(frame, z, x, y, m, 0.80f)
            }
        }

        // 地点ピン（地図と一緒に動く）
        val pinX = (cityWorldX * nTiles * effTilePx - left).roundToInt()
        val pinY = (cityWorldY * nTiles * effTilePx - top).roundToInt()
        val pinHalf = with(density) { 7.dp.toPx().roundToInt() }
        Box(
            Modifier
                .offset { IntOffset(pinX - pinHalf, pinY - pinHalf) }
                .size(14.dp)
                .clip(CircleShape)
                .background(cs.primary)
                .border(2.5.dp, Color.White, CircleShape)
        )

        // 時刻バッジ（左上）
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (frame.forecast) cs.tertiaryContainer else cs.surface.copy(alpha = 0.92f),
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
        ) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(frame.time.format(HHMM), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, softWrap = false, maxLines = 1)
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        index == n.nowIndex -> "現在"
                        frame.forecast -> "予報"
                        else -> "実況"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    softWrap = false,
                    maxLines = 1,
                    color = if (frame.forecast) cs.onTertiaryContainer else cs.onSurfaceVariant,
                )
            }
        }

        // 右下：ズーム操作＆現在地へ戻るボタン
        Column(
            Modifier.align(Alignment.BottomEnd).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (isPanned) {
                FilledTonalIconButton(
                    onClick = { centerWorldX = cityWorldX; centerWorldY = cityWorldY },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Filled.MyLocation, "現在地へ戻る", Modifier.size(18.dp))
                }
            }
            FilledTonalIconButton(
                onClick = { zoomFloat = (zoomFloat + 1f).coerceAtMost(13f) },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(Icons.Filled.Add, "拡大", Modifier.size(18.dp))
            }
            FilledTonalIconButton(
                onClick = { zoomFloat = (zoomFloat - 1f).coerceAtLeast(5f) },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(Icons.Filled.Remove, "縮小", Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun JmaRadarTile(frame: RadarFrame, z: Int, x: Int, y: Int, modifier: Modifier, alpha: Float) {
    val keyUrl = frame.tileUrl(z, x, y)
    var bmp by remember(z, x, y) { mutableStateOf(TileBitmaps.peek("crop:$keyUrl") ?: TileBitmaps.peek(keyUrl)) }
    LaunchedEffect(keyUrl) {
        bmp = TileBitmaps.getJmaOverscaled(frame, z, x, y)
    }
    bmp?.let { Image(it, null, modifier, contentScale = ContentScale.FillBounds, alpha = alpha) }
        ?: Box(modifier)
}

/** 1枚のタイル。新しい画像が読めるまで前の画像を出し続ける（再生時のちらつき防止） */
@Composable
private fun Tile(url: String, modifier: Modifier, filter: ColorFilter?, alpha: Float) {
    var bmp by remember { mutableStateOf(TileBitmaps.peek(url)) }
    LaunchedEffect(url) {
        TileBitmaps.peek(url)?.let { bmp = it; return@LaunchedEffect }
        bmp = TileBitmaps.get(url) ?: if (url.startsWith(GSI)) bmp else null
    }
    bmp?.let { Image(it, null, modifier, contentScale = ContentScale.FillBounds, colorFilter = filter, alpha = alpha) }
        ?: Box(modifier)
}

/* ---------------- 5分ごとの雨 ---------------- */

@Composable
internal fun RainChart(points: List<RainPoint>, nowIndex: Int, selected: Int, onSelect: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = cs.onSurfaceVariant)
    val nowStyle = MaterialTheme.typography.labelSmall.copy(color = cs.primary, fontWeight = FontWeight.Bold)
    val levels = RainLevel.entries.size

    Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(132.dp)
        ) {
            val labelH = 18.dp.toPx()
            val chartH = size.height - labelH
            val slot = size.width / points.size
            val barW = (slot * 0.68f).coerceAtLeast(2f)
            val minH = 3.dp.toPx()

            // 目盛り線
            for (k in 1..3) {
                val gy = chartH * (1 - k / 4f)
                drawLine(cs.outlineVariant.copy(alpha = 0.5f), Offset(0f, gy), Offset(size.width, gy), 1f)
            }
            // 予報の範囲を薄く塗る
            drawRect(cs.surfaceContainerHighest.copy(alpha = 0.5f), Offset(slot * (nowIndex + 1), 0f), Size(size.width - slot * (nowIndex + 1), chartH))

            points.forEachIndexed { i, p ->
                val cx = slot * i + slot / 2
                val mmh = p.mmh ?: 0.0
                val lv = RainLevel.of(mmh)
                val h = if (lv == null) minH else (chartH * (lv.ordinal + 1) / levels).coerceAtLeast(minH * 2)
                val color = when {
                    p.mmh == null -> cs.outlineVariant.copy(alpha = 0.4f)
                    lv == null -> cs.outlineVariant
                    lv == RainLevel.L0 -> Color(0xFFB9C3D6)
                    else -> levelColor(lv)
                }
                drawRoundRect(
                    color.copy(alpha = if (i == selected) 1f else color.alpha * 0.9f),
                    Offset(cx - barW / 2, chartH - h), Size(barW, h), CornerRadius(barW / 3),
                )
                if (i == selected) drawCircle(cs.onSurface, 2.5.dp.toPx(), Offset(cx, chartH + 4.dp.toPx()))
            }
            // 現在の線
            val nx = slot * nowIndex + slot / 2
            drawLine(cs.primary, Offset(nx, 0f), Offset(nx, chartH), 1.5.dp.toPx())

            // 時刻ラベル（15分ごと）
            points.forEachIndexed { i, p ->
                val isNow = i == nowIndex
                if (!isNow && (p.time.minute % 15 != 0 || kotlin.math.abs(i - nowIndex) < 2)) return@forEachIndexed
                val text = if (isNow) "今" else p.time.format(HHMM)
                val layout = measurer.measure(text, if (isNow) nowStyle else labelStyle, softWrap = false, maxLines = 1)
                val x = (slot * i + slot / 2 - layout.size.width / 2).coerceIn(0f, size.width - layout.size.width)
                drawText(layout, topLeft = Offset(x, chartH + 6.dp.toPx()))
            }
        }
        // タップで地図のコマを合わせる
        Row(Modifier.matchParentSize()) {
            points.indices.forEach { i ->
                Box(Modifier.weight(1f).fillMaxSize().clickable(indication = null, interactionSource = null) { onSelect(i) })
            }
        }
    }
    val sel = points.getOrNull(selected)
    Text(
        sel?.let {
            val v = it.mmh
            "${it.time.format(HHMM)}（${if (it.forecast) "予報" else "実況"}）  " +
                when { v == null -> "データなし"; v <= 0 -> "雨なし"; else -> "${rainName(v)}（${RainLevel.of(v)!!.let { l -> if (l == RainLevel.L0) "1mm/h未満" else "${l.label}mm/h以上" }}）" }
        }.orEmpty(),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp),
    )
}

@Composable
internal fun Legend(modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))) {
            RainLevel.entries.forEach { l ->
                Box(Modifier.weight(1f).fillMaxSize().background(if (l == RainLevel.L0) Color(0xFFB9C3D6) else levelColor(l)))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            RainLevel.entries.forEach { l ->
                Text(
                    if (l == RainLevel.L0) "" else l.label, style = TextStyle(fontSize = MaterialTheme.typography.labelSmall.fontSize, color = cs.onSurfaceVariant),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Text("mm/h", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.align(Alignment.End))
    }
}
