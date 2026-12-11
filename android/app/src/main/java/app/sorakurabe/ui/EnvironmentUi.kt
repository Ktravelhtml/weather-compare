package app.sorakurabe.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cyclone
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.sorakurabe.data.AirAndSky
import app.sorakurabe.data.EnvironmentBundle
import app.sorakurabe.data.EnvironmentRepository
import coil.compose.AsyncImage
import kotlin.math.roundToInt

/** Yahoo!天気「季節・大気・星空」＋α の総合ダッシュボード */
@Composable
fun AirAndSkyDashboardCard(
    air: AirAndSky,
    tempC: Double?,
    humidityPct: Double?,
    weatherText: String?,
) {
    val cs = MaterialTheme.colorScheme
    val dryness = EnvironmentRepository.drynessAdvice(tempC, humidityPct)
    val (starScore, starLabel) = EnvironmentRepository.starlightScore(weatherText, air.moonAge)

    val pm25Status = air.pm25?.let {
        when {
            it >= 70.0 -> "多い" to Color(0xFFDC2626)
            it >= 35.0 -> "やや多い" to Color(0xFFD97706)
            else -> "少ない" to Color(0xFF16A34A)
        }
    }
    val dustStatus = air.dust?.let {
        when {
            it >= 100.0 -> "多い" to Color(0xFFDC2626)
            it >= 40.0 -> "やや多い" to Color(0xFFD97706)
            else -> "飛来なし" to Color(0xFF16A34A)
        }
    }
    val aqiStatus = air.usAqi?.let {
        when {
            it >= 151 -> "不良" to Color(0xFFDC2626)
            it >= 101 -> "敏感注意" to Color(0xFFD97706)
            it >= 51 -> "普通" to Color(0xFF2563EB)
            else -> "良好" to Color(0xFF16A34A)
        }
    }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("大気質・黄砂・乾燥・星空", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text("Open-Meteo / 天文計算", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }

            // 1段目：PM2.5 / 黄砂 / AQI
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EnvTile(
                    title = "PM2.5",
                    value = air.pm25?.let { "${(it * 10).roundToInt() / 10.0}" } ?: "—",
                    unit = "μg/m³",
                    badge = pm25Status?.first,
                    badgeColor = pm25Status?.second ?: cs.outline,
                    modifier = Modifier.weight(1f),
                )
                EnvTile(
                    title = "黄砂",
                    value = air.dust?.let { "${it.roundToInt()}" } ?: "—",
                    unit = "μg/m³",
                    badge = dustStatus?.first,
                    badgeColor = dustStatus?.second ?: cs.outline,
                    modifier = Modifier.weight(1f),
                )
                EnvTile(
                    title = "大気質 AQI",
                    value = air.usAqi?.toString() ?: "—",
                    unit = "US AQI",
                    badge = aqiStatus?.first,
                    badgeColor = aqiStatus?.second ?: cs.outline,
                    modifier = Modifier.weight(1f),
                )
            }

            // 2段目：乾燥・ウイルス / 月齢 / 星空指数
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EnvTile(
                    title = "乾燥・ウイルス",
                    value = dryness?.first ?: "—",
                    unit = dryness?.second?.take(12) ?: "",
                    badge = null,
                    badgeColor = when (dryness?.first) {
                        "厳重警戒" -> Color(0xFFDC2626)
                        "警戒" -> Color(0xFFD97706)
                        else -> Color(0xFF16A34A)
                    },
                    highlightValue = dryness != null,
                    modifier = Modifier.weight(1f),
                )
                EnvTile(
                    title = "月齢 ${air.moonEmoji}",
                    value = "${air.moonAge}",
                    unit = air.moonLabel,
                    badge = null,
                    badgeColor = cs.primary,
                    modifier = Modifier.weight(1f),
                )
                EnvTile(
                    title = "今夜の星空",
                    value = "${starScore}%",
                    unit = starLabel,
                    badge = null,
                    badgeColor = if (starScore >= 60) Color(0xFF4F46E5) else cs.outline,
                    highlightValue = starScore >= 60,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun EnvTile(
    title: String,
    value: String,
    unit: String,
    badge: String?,
    badgeColor: Color,
    highlightValue: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainerLow,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (highlightValue) badgeColor else cs.onSurface,
                softWrap = false,
                maxLines = 1,
            )
            if (badge != null) {
                Surface(color = badgeColor.copy(alpha = 0.16f), shape = RoundedCornerShape(6.dp)) {
                    Text(
                        badge,
                        color = badgeColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        softWrap = false,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            } else if (unit.isNotEmpty()) {
                Text(unit, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** 気象庁 公式天気図（実況 / 24h / 48h）＆ 台風情報カード */
@Composable
fun WeatherChartAndTyphoonCard(env: EnvironmentBundle) {
    val cs = MaterialTheme.colorScheme
    val uri = LocalUriHandler.current
    var chartTab by rememberSaveable { mutableIntStateOf(0) }
    var fullScreenUrl by remember { mutableStateOf<String?>(null) }

    val charts = env.charts
    val urls = listOf(
        "実況" to charts?.nowUrl,
        "24時間予想" to charts?.ft24Url,
        "48時間予想" to charts?.ft48Url,
    )
    val activeUrl = urls.getOrNull(chartTab)?.second ?: charts?.nowUrl

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Public, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("天気図・台風情報", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { uri.openUri(EnvironmentRepository.JMA_WEATHER_MAP_URL) }) {
                    Text("気象庁 ↗", style = MaterialTheme.typography.labelSmall)
                }
            }

            // 台風ステータスバー
            Surface(
                color = if (env.typhoons.isNotEmpty()) cs.errorContainer else cs.surfaceContainerLow,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { uri.openUri(EnvironmentRepository.JMA_TYPHOON_URL) },
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Outlined.Cyclone,
                        null,
                        tint = if (env.typhoons.isNotEmpty()) cs.error else cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        if (env.typhoons.isNotEmpty()) {
                            "発生中の台風：${env.typhoons.joinToString("・") { it.name }}"
                        } else {
                            "現在、発生中の台風はありません"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = if (env.typhoons.isNotEmpty()) cs.onErrorContainer else cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(14.dp), tint = cs.primary)
                }
            }

            // 天気図 3タブ切替
            if (activeUrl != null) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    urls.forEachIndexed { idx, (label, _) ->
                        SegmentedButton(
                            selected = chartTab == idx,
                            onClick = { chartTab = idx },
                            shape = SegmentedButtonDefaults.itemShape(idx, urls.size),
                        ) {
                            Text(label, softWrap = false, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(600f / 581f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White)
                        .clickable { fullScreenUrl = activeUrl },
                ) {
                    AsyncImage(
                        model = activeUrl,
                        contentDescription = "気象庁 天気図",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Surface(
                        color = Color.Black.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Outlined.ZoomIn, null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Text("タップで拡大", color = Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }

    fullScreenUrl?.let { url ->
        WeatherChartFullScreenDialog(url = url, onClose = { fullScreenUrl = null })
    }
}

@Composable
private fun WeatherChartFullScreenDialog(url: String, onClose: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f))
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 4f)
                        if (scale > 1f) {
                            offsetX += pan.x
                            offsetY += pan.y
                        } else {
                            offsetX = 0f
                            offsetY = 0f
                        }
                    }
                },
        ) {
            AsyncImage(
                model = url,
                contentDescription = "気象庁 天気図（拡大）",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp)
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offsetX,
                        translationY = offsetY,
                    ),
            )
            IconButton(
                onClick = onClose,
                modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
            ) {
                Icon(Icons.Outlined.Close, "閉じる", tint = Color.White)
            }
        }
    }
}
