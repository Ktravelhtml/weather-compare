package app.sorakurabe.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.sorakurabe.data.SoraAIService

@Composable
fun SoraAITab(
    st: UiState,
    onRefreshBriefing: () -> Unit,
    onAsk: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val accent = Color(0xFF7C4DFF)
    var input by remember { mutableStateOf("") }
    val presets = listOf(
        "今日傘いる？",
        "おすすめの服装は？",
        "洗濯いつ取り込むべき？",
        "気圧で頭痛になりそう？",
        "お出かけに良い時間帯は？",
    )

    if (!SoraAIService.isConfigured) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("ソラAIのAPIキーが設定されていません", color = cs.onSurfaceVariant)
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.AutoAwesome, null, tint = accent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "ソラAI 今日のひとこと（${st.city.name}）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.weight(1f))
                            if (st.aiBriefingLoading) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                IconButton(onClick = onRefreshBriefing, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Outlined.Refresh, "更新", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        when {
                            st.aiBriefing != null -> Text(st.aiBriefing, style = MaterialTheme.typography.bodyMedium)
                            st.aiBriefingLoading -> Text("3社の予報と気圧変化を分析しています...", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            st.aiBriefingError != null -> Text("分析を取得できませんでした（${st.aiBriefingError}）", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            else -> Text("天気データ読み込み後に3社比較アドバイスを生成します。", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }

            if (st.aiChatMessages.isEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "よくある質問（タップで質問）",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                        presets.forEach { p ->
                            Surface(
                                color = accent.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(99.dp),
                                modifier = Modifier.clickable { onAsk(p) },
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(Icons.Outlined.AutoAwesome, null, tint = accent, modifier = Modifier.size(14.dp))
                                    Text(p, style = MaterialTheme.typography.labelMedium, color = accent, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            } else {
                items(st.aiChatMessages) { msg ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start,
                    ) {
                        Surface(
                            color = if (msg.isUser) cs.primary else cs.surfaceVariant,
                            contentColor = if (msg.isUser) cs.onPrimary else cs.onSurfaceVariant,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.padding(
                                start = if (msg.isUser) 40.dp else 0.dp,
                                end = if (msg.isUser) 0.dp else 40.dp,
                            ),
                        ) {
                            Text(
                                msg.text,
                                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
                if (st.aiChatLoading) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("ソラAIが考えています...", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("ソラAIに天気や予定を質問...") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    val q = input.trim()
                    if (q.isNotEmpty() && !st.aiChatLoading) {
                        input = ""
                        onAsk(q)
                    }
                },
                enabled = input.isNotBlank() && !st.aiChatLoading,
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, "送信")
            }
        }
    }
}
