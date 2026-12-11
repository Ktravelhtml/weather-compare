package app.sorakurabe.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import app.sorakurabe.data.DisasterBundle
import app.sorakurabe.data.DisasterRepository
import app.sorakurabe.data.NewsItem
import app.sorakurabe.data.NewsKind
import app.sorakurabe.data.PrefWarning
import app.sorakurabe.data.QuakeItem
import app.sorakurabe.data.Source
import app.sorakurabe.data.dateText
import coil.compose.AsyncImage

private enum class NewsFilter(val key: String?, val label: String) {
    ALL(null, "すべて"),
    WN("weathernews", "ウェザーニュース"),
    TENKI("tenki", "tenki.jp"),
    DISASTER("disaster", "地震・警報"),
}

@Composable
fun NewsTab(
    st: UiState,
    onOpenArticle: (NewsItem) -> Unit,
    onOpenDisasterMap: (DisasterMapMode) -> Unit,
    onRetry: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var filterName by rememberSaveable { mutableStateOf(NewsFilter.ALL.name) }
    val filter = NewsFilter.valueOf(filterName)
    val news = st.news

    when {
        news.data == null && news.loading -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        news.data == null && news.error != null -> {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("気象ニュースを取得できませんでした", style = MaterialTheme.typography.titleMedium)
                    Text(news.error, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    TextButton(onClick = onRetry) { Text("再試行") }
                }
            }
        }
        news.data != null -> {
            val bundle = news.data
            val failedSources = bundle.sources.filter { !it.ok }
            val merged = bundle.sources
                .filter { it.ok && (filter.key == null || it.key == filter.key) }
                .flatMap { it.items }
                .sortedByDescending { it.date ?: "" }

            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        NewsFilter.entries.forEach { f ->
                            FilterChip(
                                selected = filter == f,
                                onClick = { filterName = f.name },
                                label = { Text(f.label) },
                            )
                        }
                    }
                }

                items(failedSources, key = { "err_${it.key}" }) { src ->
                    Surface(
                        color = cs.errorContainer,
                        contentColor = cs.onErrorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${src.label}: 取得できませんでした（${src.error ?: "不明なエラー"}）",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onRetry) { Text("再試行") }
                        }
                    }
                }

                if (filter == NewsFilter.DISASTER) {
                    val dis = st.disaster.data
                    if (dis == null && st.disaster.loading) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                    } else if (dis != null) {
                        item { DisasterFullSection(dis, onOpenDisasterMap) }
                    } else {
                        item {
                            Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                                TextButton(onClick = onRetry) { Text("地震・警報を再取得") }
                            }
                        }
                    }
                } else if (merged.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                            Text("表示できる記事がありません", color = cs.onSurfaceVariant)
                        }
                    }
                } else {
                    items(merged, key = { it.url }) { item ->
                        NewsRow(item = item, onClick = { onOpenArticle(item) })
                    }
                }
            }
        }
    }
}

@Composable
private fun NewsRow(item: NewsItem, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val wx = LocalWx.current
    val isWn = item.source == "weathernews"
    val dotColor = if (isWn) wx.source(Source.WEATHERNEWS) else wx.source(Source.TENKI)
    val srcLabel = if (isWn) "ウェザーニュース" else "tenki.jp"
    val (badgeBg, badgeFg) = when (item.kind) {
        NewsKind.NEWS -> cs.primary.copy(alpha = 0.14f) to cs.primary
        NewsKind.FORECASTER -> cs.tertiary.copy(alpha = 0.16f) to cs.tertiary
        NewsKind.COLUMN -> cs.secondary.copy(alpha = 0.16f) to cs.secondary
    }

    ElevatedCard(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                    Text(srcLabel, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, softWrap = false, maxLines = 1)
                    Surface(color = badgeBg, shape = RoundedCornerShape(99.dp)) {
                        Text(
                            item.kind.label,
                            Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = badgeFg,
                            softWrap = false,
                            maxLines = 1,
                        )
                    }
                    Text(
                        item.dateText() ?: "—",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        softWrap = false,
                        maxLines = 1,
                    )
                }
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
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
            if (!item.image.isNullOrBlank()) {
                AsyncImage(
                    model = item.image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 96.dp, height = 72.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(cs.surfaceContainerHighest),
                )
            }
        }
    }
}

@Composable
fun DisasterSummaryCard(bundle: DisasterBundle, onOpenDisasterMap: (DisasterMapMode) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val latestQuake = bundle.quakes.firstOrNull()
    val warningAreas = bundle.warnings.size

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("全国の地震・警報", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onOpenDisasterMap(DisasterMapMode.QUAKE) }) { Text("地図で見る") }
            }
            if (latestQuake != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onOpenDisasterMap(DisasterMapMode.QUAKE) }
                        .background(cs.surfaceContainerLow)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    QuakeBadge(latestQuake.maxIntensity)
                    Column(Modifier.weight(1f)) {
                        Text(latestQuake.epicenter, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${latestQuake.timeText} · M${latestQuake.magnitude} · タップして震源マップ",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onOpenDisasterMap(DisasterMapMode.WARNING) }
                    .background(cs.surfaceContainerLow)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (warningAreas > 0) "全国 ${warningAreas}地域で警報・注意報を発表中" else "現在、全国の警報・注意報はありません",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                Text("警報マップ 〉", style = MaterialTheme.typography.labelSmall, color = cs.primary, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun DisasterFullSection(bundle: DisasterBundle, onOpenDisasterMap: (DisasterMapMode) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val uri = LocalUriHandler.current

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 最新の地震一覧
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("最新の地震情報", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { onOpenDisasterMap(DisasterMapMode.QUAKE) }) { Text("地図で見る") }
                    TextButton(onClick = { uri.openUri(DisasterRepository.YAHOO_QUAKE_URL) }) { Text("Yahoo! ↗") }
                }
                if (bundle.quakes.isEmpty()) {
                    Text("最近の地震情報はありません", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                } else {
                    bundle.quakes.forEach { q ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onOpenDisasterMap(DisasterMapMode.QUAKE) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            QuakeBadge(q.maxIntensity)
                            Column(Modifier.weight(1f)) {
                                Text(q.epicenter, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text("${q.timeText} · マグニチュード ${q.magnitude}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        // 各地の警報・注意報一覧
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("各地の警報・注意報（${bundle.warnings.size}地域）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { onOpenDisasterMap(DisasterMapMode.WARNING) }) { Text("地図で見る") }
                    TextButton(onClick = { uri.openUri(DisasterRepository.YAHOO_WARN_URL) }) { Text("Yahoo! ↗") }
                }
                if (bundle.warnings.isEmpty()) {
                    Text("現在、発表中の警報・注意報はありません", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                } else {
                    bundle.warnings.take(25).forEach { pref ->
                        PrefWarningRow(pref) { uri.openUri(DisasterRepository.YAHOO_WARN_URL) }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuakeBadge(intensity: String) {
    val bg = when {
        intensity.startsWith("6") || intensity.startsWith("7") -> Color(0xFFB71C1C)
        intensity.startsWith("5") -> Color(0xFFD84315)
        intensity.startsWith("4") -> Color(0xFFEF6C00)
        intensity.startsWith("3") -> Color(0xFFF9A825)
        else -> Color(0xFF1565C0)
    }
    Surface(color = bg, shape = RoundedCornerShape(8.dp)) {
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
private fun PrefWarningRow(pref: PrefWarning, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val levelColor = when {
        pref.maxLevel >= 5 -> Color(0xFF6A1B9A)
        pref.maxLevel >= 3 -> Color(0xFFC62828)
        else -> Color(0xFFEF6C00)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(pref.areaName, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(
            pref.alerts.joinToString("・") { it.name },
            style = MaterialTheme.typography.bodySmall,
            color = levelColor,
        )
    }
}
