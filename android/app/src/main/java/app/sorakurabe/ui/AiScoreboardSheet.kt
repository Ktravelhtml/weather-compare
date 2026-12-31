@file:OptIn(ExperimentalMaterial3Api::class)

package app.sorakurabe.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sorakurabe.data.AiFullPayload
import app.sorakurabe.data.Source
import java.util.Locale

private fun modelLabel(key: String): String = when (key) {
    "weathernews" -> "ウェザーニュース"
    "yahoo" -> "Yahoo!天気"
    "tenki" -> "tenki.jp"
    "jma_seamless" -> "JMA (気象庁)"
    "ecmwf_ifs025" -> "ECMWF (欧州)"
    "gfs_seamless" -> "GFS (米国)"
    "icon_seamless" -> "ICON (独)"
    "ai_blend" -> "ソラクラベAI"
    else -> key
}

@Composable
fun AiScoreboardSheet(
    meta: AiFullPayload,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val aiColor = LocalWx.current.source(Source.SORAKURABE_AI)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ヘッダー
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(aiColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.AutoAwesome, null, tint = aiColor, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "ソラクラベAI 根拠＆30日成績表",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    val distNote = if (meta.distanceKm > 0.5) "（約${String.format(Locale.US, "%.0f", meta.distanceKm)}km）" else ""
                    Text(
                        "学習基準: ${meta.nearestCityName}モデル$distNote · ステージ ${meta.stage.uppercase()}",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
                Surface(color = aiColor.copy(alpha = 0.16f), shape = RoundedCornerShape(99.dp)) {
                    Text(
                        when (meta.confidence) {
                            "high" -> "高信頼"
                            "low" -> "要注意"
                            else -> "標準"
                        },
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = aiColor,
                    )
                }
            }

            // 予測誤差幅と学習データ件数
            Surface(
                color = cs.surfaceContainerLow,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    StatCell("最高予測幅", meta.predTmaxErr?.let { "±${String.format(Locale.US, "%.1f", it)}℃" } ?: "—", aiColor)
                    StatCell("最低予測幅", meta.predTminErr?.let { "±${String.format(Locale.US, "%.1f", it)}℃" } ?: "—", aiColor)
                    StatCell("学習サンプル", "${meta.scoreboard.trainSamples}日", cs.onSurface)
                    StatCell("実運用採点", "${meta.scoreboard.liveSampleDays}日", cs.onSurface)
                }
            }

            // 今回信頼した各モデルの重み内訳
            if (meta.weightsTmax.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "今回のAI根拠（最高気温の信頼重み）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    meta.weightsTmax.entries.sortedByDescending { it.value }.forEach { (k, w) ->
                        val pct = (w * 100.0).coerceIn(0.0, 100.0)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                modelLabel(k),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.width(110.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(cs.surfaceContainerHighest),
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth((pct / 100.0).toFloat().coerceIn(0.02f, 1f))
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(aiColor),
                                )
                            }
                            Text(
                                "${String.format(Locale.US, "%.0f", pct)}%",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(38.dp),
                                textAlign = TextAlign.End,
                            )
                        }
                    }
                }
            }

            // 実運用（国内3社＋世界4モデル＋ソラクラベAI 全8社比較） vs 過去30日検証（参考）のタブ切替
            HorizontalDivider(color = cs.outlineVariant)
            var showLiveTab by remember(meta.scoreboard) {
                mutableStateOf(meta.scoreboard.liveRanking.isNotEmpty())
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.EmojiEvents, null, tint = Color(0xFFF59E0B), modifier = Modifier.size(18.dp))
                    Text(
                        "ガチ成績表（${meta.scoreboard.cityName}・アメダス実測比較）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }

                // タブ切替（実運用 8社 vs 過去30日検証）
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(cs.surfaceContainerHighest)
                        .padding(3.dp),
                ) {
                    listOf(
                        true to "実運用・国内3社含む (${meta.scoreboard.liveSampleDays}日)",
                        false to "過去30日検証（参考）",
                    ).forEach { (isLive, label) ->
                        val sel = showLiveTab == isLive
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (sel) aiColor else Color.Transparent)
                                .clickable { showLiveTab = isLive }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                color = if (sel) Color.White else cs.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }

                val rowsToShow = if (showLiveTab) {
                    meta.scoreboard.liveRanking
                } else {
                    meta.scoreboard.backtestRanking.ifEmpty { meta.scoreboard.ranking }
                }

                Text(
                    if (showLiveTab) {
                        "※ ウェザーニュース・Yahoo!天気・tenki.jp・世界4モデル・ソラクラベAIを毎日0:30にアメダス実測でガチ採点した実運用成績です。"
                    } else {
                        "※ 未見の過去30日データによる参考検証です。国内3社は過去予報アーカイブが非公開のため、運用開始後の『実運用』タブに毎日蓄積されます。"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )

                if (rowsToShow.isEmpty()) {
                    Surface(
                        color = cs.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "実運用の採点データを蓄積中です（毎日0:30 JSTに前日分の国内3社＋AIを自動採点します）。",
                            Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("モデル / サイト", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1.7f))
                        Text("最高誤差", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(0.9f), textAlign = TextAlign.End)
                        Text("最低誤差", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(0.9f), textAlign = TextAlign.End)
                        Text("雨的中", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(0.8f), textAlign = TextAlign.End)
                    }
                    rowsToShow.forEachIndexed { idx, row ->
                        val isAi = row.sourceId == "ai_blend"
                        val isDomestic = row.sourceId in setOf("weathernews", "yahoo", "tenki")
                        Surface(
                            color = when {
                                isAi -> aiColor.copy(alpha = 0.14f)
                                isDomestic -> cs.primaryContainer.copy(alpha = 0.45f)
                                else -> cs.surfaceContainerLow
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${idx + 1}. ${row.label}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isAi || isDomestic) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isAi) aiColor else cs.onSurface,
                                    modifier = Modifier.weight(1.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Column(Modifier.weight(0.9f), horizontalAlignment = Alignment.End) {
                                    Text(
                                        row.maeTmax?.let { "${String.format(Locale.US, "%.2f", it)}°" } ?: "—",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isAi) FontWeight.Bold else FontWeight.Normal,
                                    )
                                    if (row.maeTmax != null && row.tmaxDays > 0) {
                                        Text("${row.tmaxDays}日", style = MaterialTheme.typography.labelSmall, fontSize = 9.sp, color = cs.onSurfaceVariant)
                                    }
                                }
                                Column(Modifier.weight(0.9f), horizontalAlignment = Alignment.End) {
                                    Text(
                                        row.maeTmin?.let { "${String.format(Locale.US, "%.2f", it)}°" } ?: "—",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                    if (row.maeTmin != null && row.tminDays > 0) {
                                        Text("${row.tminDays}日", style = MaterialTheme.typography.labelSmall, fontSize = 9.sp, color = cs.onSurfaceVariant)
                                    }
                                }
                                Column(Modifier.weight(0.8f), horizontalAlignment = Alignment.End) {
                                    Text(
                                        row.rainHitRate?.let { "${String.format(Locale.US, "%.0f", it)}%" } ?: "—",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                    if (row.rainHitRate != null && row.rainDays > 0) {
                                        Text("${row.rainDays}日", style = MaterialTheme.typography.labelSmall, fontSize = 9.sp, color = cs.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Text(
                "気象庁アメダス公式実測（観測所 ${meta.stationId}）を唯一の正解として毎日答え合わせ＆毎週Shadow検証し、精度改善時のみ自動昇格します。${meta.legalNotice}",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = color)
    }
}
