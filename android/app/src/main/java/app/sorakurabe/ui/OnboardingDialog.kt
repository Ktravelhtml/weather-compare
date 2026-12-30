package app.sorakurabe.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

private data class OnboardingPage(
    val icon: ImageVector,
    val colors: List<Color>,
    val badge: String,
    val title: String,
    val description: String,
    val bullets: List<String>,
)

private val ONBOARDING_PAGES = listOf(
    OnboardingPage(
        icon = Icons.Filled.WbSunny,
        colors = listOf(Color(0xFF1E88E5), Color(0xFF42A5F5)),
        badge = "STEP 1 / 4",
        title = "4社の天気を\nひと目で比較",
        description = "ウェザーニュース・Yahoo!天気・tenki.jpに加え、アメダス実測で学習する独自AI「ソラクラベAI」の予報を4行比較。予報の一致度もすぐ分かります。",
        bullets = listOf("1時間ごと・今日明日・週間を1タップ切替", "現在地の警報・注意報もトップに常時表示"),
    ),
    OnboardingPage(
        icon = Icons.Filled.Radar,
        colors = listOf(Color(0xFF00897B), Color(0xFF26A69A)),
        badge = "STEP 2 / 4",
        title = "動く雨雲レーダー\n＆地震・警報マップ",
        description = "5分ごとの高解像度雨雲をドラッグ＆ピンチで自在に確認。直近の地震震源や全国各地の警報もアプリ内マップで見られます。",
        bullets = listOf("あと何分で降る・止むかを自動計算", "震源マップ＆全国の警報マップを搭載"),
    ),
    OnboardingPage(
        icon = Icons.Filled.Checkroom,
        colors = listOf(Color(0xFFFB8C00), Color(0xFFFFB74D)),
        badge = "STEP 3 / 4",
        title = "傘・洗濯・気圧\n毎日の判断をまとめて",
        description = "4社多数決の傘判定、今から干したときの洗濯乾き予想、頭痛対策の気圧グラフ、服装＆WBGT熱中症警戒まで全部入り。",
        bullets = listOf("夜間でも「今」から1時間刻みで洗濯予想", "6時間の気圧急降下を検知して頭痛対策"),
    ),
    OnboardingPage(
        icon = Icons.Filled.AutoAwesome,
        colors = listOf(Color(0xFF6A1B9A), Color(0xFFAB47BC)),
        badge = "STEP 4 / 4",
        title = "ソラAI＆広告なし\nニュースリーダー",
        description = "専用タブの「ソラAI」に服装や予定をそのまま質問。気象ニュースも広告カットの専用リーダーで快適に読めます。",
        bullets = listOf("広告ゼロ・完全無料でサクサク動作", "メニューからいつでもこのガイドを再表示"),
    ),
)

@Composable
fun OnboardingDialog(onFinish: () -> Unit) {
    val pagerState = rememberPagerState(pageCount = { ONBOARDING_PAGES.size })
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme

    Dialog(
        onDismissRequest = onFinish,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = cs.surface) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onFinish) { Text("スキップ") }
                }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) { pageIdx ->
                    val page = ONBOARDING_PAGES[pageIdx]
                    Column(
                        Modifier.fillMaxSize().padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            Modifier
                                .size(120.dp)
                                .clip(RoundedCornerShape(32.dp))
                                .background(Brush.linearGradient(page.colors)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(page.icon, null, tint = Color.White, modifier = Modifier.size(60.dp))
                        }

                        Spacer(Modifier.height(24.dp))
                        Surface(
                            color = page.colors.first().copy(alpha = 0.14f),
                            shape = RoundedCornerShape(99.dp),
                        ) {
                            Text(
                                page.badge,
                                Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = page.colors.first(),
                            )
                        }

                        Spacer(Modifier.height(14.dp))
                        Text(
                            page.title,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )

                        Spacer(Modifier.height(12.dp))
                        Text(
                            page.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )

                        Spacer(Modifier.height(22.dp))
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(cs.surfaceContainerLow)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            page.bullets.forEach { b ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(page.colors.first()))
                                    Text(b, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }

                // ページインジケーター
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(ONBOARDING_PAGES.size) { idx ->
                        val active = pagerState.currentPage == idx
                        Box(
                            Modifier
                                .padding(horizontal = 4.dp)
                                .height(8.dp)
                                .width(if (active) 24.dp else 8.dp)
                                .clip(CircleShape)
                                .background(if (active) cs.primary else cs.outlineVariant),
                        )
                    }
                }

                val isLast = pagerState.currentPage == ONBOARDING_PAGES.lastIndex
                Button(
                    onClick = {
                        if (isLast) onFinish()
                        else scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(
                        if (isLast) "ソラクラベをはじめる" else "次へ",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}
