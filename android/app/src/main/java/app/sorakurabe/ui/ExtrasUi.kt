package app.sorakurabe.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.WbTwilight
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sorakurabe.data.Alert
import app.sorakurabe.data.LifeIndex
import app.sorakurabe.data.SunTimes

/* ================================ 警報・注意報 ================================ */

/** レベルごとの色（気象庁の配色に近い：注意報=黄、警報=赤、危険警報=紫、特別警報=黒） */
private fun alertColors(level: Int): Pair<Color, Color> = when (level) {
    5 -> Color(0xFF0C0C0C) to Color.White
    4 -> Color(0xFFAA00AA) to Color.White
    3 -> Color(0xFFE6262B) to Color.White
    else -> Color(0xFFF2E700) to Color(0xFF1A1A1A)
}

private fun levelLabel(level: Int) = when (level) {
    5 -> "特別警報"; 4 -> "危険警報"; 3 -> "警報"; else -> "注意報"
}

@Composable
fun AlertStrip(alerts: List<Alert>, area: String?, class20: String?) {
    if (alerts.isEmpty()) return
    val uri = LocalUriHandler.current
    val top = alerts.maxOf { it.level }
    val (bg, fg) = alertColors(top)
    Surface(
        color = bg, contentColor = fg, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable {
            uri.openUri("https://www.jma.go.jp/bosai/warning/" + (class20?.let { "#area_type=class20s&area_code=$it&lang=ja" } ?: ""))
        },
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.WarningAmber, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("${levelLabel(top)}（レベル$top）", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            // 種類が多いときは横にスクロール
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                alerts.forEach { a ->
                    val (b, f) = alertColors(a.level)
                    Box(
                        Modifier.clip(RoundedCornerShape(8.dp)).background(if (a.level == top) fg.copy(alpha = 0.14f) else b)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(a.name, style = MaterialTheme.typography.labelMedium, color = if (a.level == top) fg else f, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
    area?.let {
        Text(
            "$it に発表中（気象庁）", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp, top = 2.dp),
        )
    }
}

/* ================================ 日の出・日の入り ================================ */

@Composable
fun SunCard(days: List<SunTimes>) {
    val cs = MaterialTheme.colorScheme
    val today = days.firstOrNull() ?: return
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.WbTwilight, null, tint = Color(0xFFFF8A00), modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(14.dp))
            SunStat("日の出", today.rise?.format(HHMM) ?: "—", Modifier.weight(1f))
            SunStat("日の入り", today.set?.format(HHMM) ?: "—", Modifier.weight(1f))
            SunStat("昼の長さ", today.daylightMinutes?.let { "${it / 60}時間${it % 60}分" } ?: "—", Modifier.weight(1.3f))
        }
        days.getOrNull(1)?.let { t ->
            Text(
                "明日　日の出 ${t.rise?.format(HHMM) ?: "—"}　日の入り ${t.set?.format(HHMM) ?: "—"}",
                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
                modifier = Modifier.padding(start = 58.dp, bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun SunStat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, softWrap = false, maxLines = 1)
    }
}

/* ================================ 生活指数 ================================ */

/** 生活指数（tenki.jp）。横スクロールのカード */
@Composable
fun LifeIndexRow(items: List<LifeIndex>, onOpen: () -> Unit) {
    if (items.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { i ->
            ElevatedCard(Modifier.width(132.dp).clickable(onClick = onOpen)) {
                Column(Modifier.padding(12.dp).height(92.dp)) {
                    Text(i.title, style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(if (i.value.isNotEmpty() && i.value.all { it.isDigit() }) "指数 ${i.value}" else i.value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    i.comment?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/* ================================ 天気概況 ================================ */

@Composable
fun OverviewTextCard(text: String, office: String?) {
    val cs = MaterialTheme.colorScheme
    var open by rememberSaveable { mutableStateOf(false) }
    ElevatedCard(Modifier.fillMaxWidth().animateContentSize().clickable { open = !open }) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Article, null, tint = cs.primary)
                Spacer(Modifier.width(10.dp))
                Text("天気概況", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                office?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) }
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "閉じる" else "開く")
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n"),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
