@file:OptIn(ExperimentalMaterial3Api::class)

package app.sorakurabe.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Checkroom
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.sorakurabe.data.ClothingAdvice
import app.sorakurabe.data.ConsensusReport
import app.sorakurabe.data.HeatstrokeLevel
import app.sorakurabe.data.PressureForecast
import app.sorakurabe.data.PressureRisk
import app.sorakurabe.data.SoraAIMessage
import app.sorakurabe.data.SoraAIService
import java.util.Locale

@Composable
fun ConsensusCard(report: ConsensusReport) {
    val tint = when {
        report.score >= 88 -> Color(0xFF2E7D32)
        report.score >= 75 -> Color(0xFF1565C0)
        report.score >= 55 -> Color(0xFFEF6C00)
        else -> Color(0xFFC62828)
    }
    ElevatedCard {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                color = tint.copy(alpha = 0.14f),
                shape = RoundedCornerShape(99.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        if (report.isDivergent) Icons.Outlined.WarningAmber else Icons.Outlined.Verified,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        "信頼度 ${report.score}%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = tint,
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(report.headline, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(report.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun SoraAICard(
    cityName: String,
    briefing: String?,
    loading: Boolean,
    error: String?,
    chatMessages: List<SoraAIMessage>,
    chatLoading: Boolean,
    onRefresh: () -> Unit,
    onAsk: (String) -> Unit,
) {
    if (!SoraAIService.isConfigured) return
    var openChat by remember { mutableStateOf(false) }
    val accent = Color(0xFF7C4DFF)

    ElevatedCard {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.AutoAwesome, null, tint = accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("ソラAI 今日のひとこと", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                if (loading) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = onRefresh, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Refresh, "更新", modifier = Modifier.size(18.dp))
                    }
                }
            }

            when {
                briefing != null -> Text(briefing, style = MaterialTheme.typography.bodyMedium)
                loading -> Text("3社の予報と気圧変化を分析しています...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error != null -> Text("分析を取得できませんでした（$error）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> Text("天気データの読み込み後に3社比較のAIアドバイスを生成します。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FilledTonalButton(onClick = { openChat = true }) {
                    Icon(Icons.Outlined.AutoAwesome, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("ソラAIに質問する")
                }
            }
        }
    }

    if (openChat) {
        SoraAIChatSheet(
            cityName = cityName,
            messages = chatMessages,
            loading = chatLoading,
            onAsk = onAsk,
            onDismiss = { openChat = false },
        )
    }
}

@Composable
private fun SoraAIChatSheet(
    cityName: String,
    messages: List<SoraAIMessage>,
    loading: Boolean,
    onAsk: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var input by remember { mutableStateOf("") }
    val presets = listOf("今日傘いる？", "おすすめの服装は？", "洗濯いつ取り込むべき？", "気圧で頭痛になりそう？")

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("ソラAI（$cityName）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))

            if (messages.isEmpty()) {
                Text("3社予報・気圧・体感温度をもとに何でもお答えします。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { p ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(99.dp),
                            modifier = Modifier.clickable { onAsk(p) },
                        ) {
                            Text(p, Modifier.padding(horizontal = 12.dp, vertical = 7.dp), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().height(260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(messages) { msg ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start,
                        ) {
                            Surface(
                                color = if (msg.isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = if (msg.isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Text(msg.text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (loading) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text("ソラAIが考えています...", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("天気や予定について質問...") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        val q = input.trim()
                        if (q.isNotEmpty() && !loading) {
                            input = ""
                            onAsk(q)
                        }
                    },
                    enabled = input.isNotBlank() && !loading,
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, "送信")
                }
            }
        }
    }
}

@Composable
fun ComfortAndClothingCard(advice: ClothingAdvice, maxUv: Double?) {
    ElevatedCard {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF00897B).copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Checkroom, null, tint = Color(0xFF00897B), modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("服装・体感", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(advice.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("体感 ${String.format(Locale.US, "%.1f", advice.feelsLike)}°", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (maxUv != null) {
                        Text("最大UV ${String.format(Locale.US, "%.1f", maxUv)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(advice.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            advice.heatstroke?.let { heat ->
                val tint = when (heat) {
                    HeatstrokeLevel.DANGER, HeatstrokeLevel.SEVERE -> Color(0xFFC62828)
                    HeatstrokeLevel.WARNING -> Color(0xFFEF6C00)
                    else -> Color(0xFF2E7D32)
                }
                Surface(color = tint.copy(alpha = 0.14f), shape = RoundedCornerShape(99.dp)) {
                    Text(
                        "熱中症警戒（WBGT推定）: ${heat.label}",
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tint,
                    )
                }
            }
        }
    }
}

@Composable
fun PressureChartCard(forecast: PressureForecast) {
    if (forecast.points.isEmpty()) return
    val riskColor = when (forecast.risk) {
        PressureRisk.NORMAL -> Color(0xFF2E7D32)
        PressureRisk.CAUTION -> Color(0xFFF9A825)
        PressureRisk.WARNING -> Color(0xFFEF6C00)
        PressureRisk.SEVERE -> Color(0xFFC62828)
    }

    ElevatedCard {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Speed, null, tint = riskColor, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("気圧・頭痛予報", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Surface(color = riskColor.copy(alpha = 0.15f), shape = RoundedCornerShape(99.dp)) {
                    Text(
                        forecast.risk.label,
                        Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = riskColor,
                    )
                }
                Spacer(Modifier.weight(1f))
                forecast.currentHpa?.let {
                    Text("${String.format(Locale.US, "%.1f", it)} hPa", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                }
            }

            Text(forecast.risk.advice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (forecast.maxDrop6h <= -2.0 && forecast.maxDropAtLabel != null) {
                Text(
                    "最大低下: ${String.format(Locale.US, "%.1f", forecast.maxDrop6h)} hPa（${forecast.maxDropAtLabel}）",
                    style = MaterialTheme.typography.labelSmall,
                    color = riskColor,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            val pts = forecast.points
            val minP = (pts.minOf { it.hpa }) - 1.5
            val maxP = (pts.maxOf { it.hpa }) + 1.5
            val span = (maxP - minP).coerceAtLeast(1.0)

            Canvas(Modifier.fillMaxWidth().height(92.dp).padding(vertical = 4.dp)) {
                if (pts.size < 2) return@Canvas
                val linePath = Path()
                val fillPath = Path()
                val stepX = size.width / (pts.size - 1)
                pts.forEachIndexed { idx, p ->
                    val x = idx * stepX
                    val y = size.height - (((p.hpa - minP) / span).toFloat() * size.height)
                    if (idx == 0) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, size.height)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    if (idx == pts.lastIndex) {
                        fillPath.lineTo(x, size.height)
                        fillPath.close()
                    }
                }
                drawPath(
                    fillPath,
                    brush = Brush.verticalGradient(listOf(riskColor.copy(alpha = 0.25f), Color.Transparent)),
                )
                drawPath(
                    linePath,
                    color = riskColor,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                // First point dot
                val y0 = size.height - (((pts.first().hpa - minP) / span).toFloat() * size.height)
                drawCircle(riskColor, radius = 4.dp.toPx(), center = Offset(0f, y0))
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val labels = listOf(pts.first(), pts[pts.size / 3], pts[(pts.size * 2) / 3], pts.last())
                labels.forEach { p ->
                    Text(p.hourLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun WeatherMetricsGrid(
    humidity: Double?,
    temp: Double?,
    wind: Double?,
    windDir: String?,
    hpa: Double?,
    pressureRiskLabel: String?,
    maxUv: Double?,
    feelsLike: Double?,
    clothingTitle: String?,
) {
    val dewPoint = if (temp != null && humidity != null && humidity > 0) {
        val a = 17.27
        val b = 237.7
        val gamma = (a * temp) / (b + temp) + kotlin.math.ln(humidity / 100.0)
        (b * gamma) / (a - gamma)
    } else null

    val uvSub = when {
        maxUv == null -> "—"
        maxUv >= 8 -> "非常に強い"
        maxUv >= 6 -> "強い・対策推奨"
        maxUv >= 3 -> "中程度"
        else -> "弱い"
    }

    val tiles = listOf(
        Triple("湿度", humidity?.let { "${it.toInt()}%" } ?: "—", dewPoint?.let { "露点 ${String.format(Locale.US, "%.1f", it)}°" } ?: "—"),
        Triple("風速", wind?.let { "${String.format(Locale.US, "%.1f", it)} m/s" } ?: "—", windDir?.let { "${it}の風" } ?: "穏やか"),
        Triple("気圧", hpa?.let { "${it.toInt()} hPa" } ?: "—", pressureRiskLabel ?: "—"),
        Triple("最大UV", maxUv?.let { String.format(Locale.US, "%.1f", it) } ?: "—", uvSub),
        Triple("体感温度", feelsLike?.let { "${String.format(Locale.US, "%.1f", it)}°" } ?: "—", clothingTitle ?: "—"),
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (title, value, sub) ->
                    ElevatedCard(Modifier.weight(1f)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
