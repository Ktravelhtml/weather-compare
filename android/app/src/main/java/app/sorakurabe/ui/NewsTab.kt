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
import app.sorakurabe.data.NewsItem
import app.sorakurabe.data.NewsKind
import app.sorakurabe.data.Source
import app.sorakurabe.data.dateText
import coil.compose.AsyncImage

private enum class NewsFilter(val key: String?, val label: String) {
    ALL(null, "すべて"),
    WN("weathernews", "ウェザーニュース"),
    TENKI("tenki", "tenki.jp"),
}

@Composable
fun NewsTab(
    st: UiState,
    onOpenArticle: (NewsItem) -> Unit,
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

                if (merged.isEmpty()) {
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
                    Text(srcLabel, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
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
