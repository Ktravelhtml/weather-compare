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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checkroom
import androidx.compose.material.icons.outlined.Umbrella
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.sorakurabe.data.City
import app.sorakurabe.data.DryResult
import app.sorakurabe.data.HourPoint
import app.sorakurabe.data.Hourly
import app.sorakurabe.data.JST
import app.sorakurabe.data.Laundry
import app.sorakurabe.data.Source
import app.sorakurabe.data.SourceResult
import app.sorakurabe.data.Sun
import app.sorakurabe.data.SunTimes
import app.sorakurabe.data.Umbrella
import app.sorakurabe.data.UmbrellaLevel
import app.sorakurabe.data.UmbrellaVerdict
import app.sorakurabe.data.WashKind
import app.sorakurabe.data.WashPlan
import app.sorakurabe.data.WashRepository
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

private fun okPoints(results: Map<Source, SourceResult<Hourly>>): Map<Source, List<HourPoint>> =
    Source.entries.mapNotNull { s -> (results[s] as? SourceResult.Ok)?.data?.points?.let { s to it } }.toMap()

/** 「19時」、今日以外は「明日 6時」 */
private fun whenText(t: LocalDateTime, today: LocalDate = LocalDate.now(JST)): String = when (t.toLocalDate()) {
    today -> "${t.hour}時"
    today.plusDays(1) -> "明日${t.hour}時"
    else -> "${t.dayOfMonth}日${t.hour}時"
}

/** 10分単位に丸めた「14:30」 */
private fun clock(t: LocalDateTime): String {
    val r = t.truncatedTo(ChronoUnit.HOURS).plusMinutes(((t.minute + 5) / 10 * 10).toLong())
    val today = LocalDate.now(JST)
    val prefix = if (r.toLocalDate() == today) "" else if (r.toLocalDate() == today.plusDays(1)) "明日 " else "${r.dayOfMonth}日 "
    return prefix + "%d:%02d".format(r.hour, r.minute)
}

/** 乾き具合を「6割」のように表す（確率と紛れないように%は使わない） */
private fun wari(percent: Int): String = "${(percent / 10.0).roundToInt().coerceIn(0, 9)}割"

/* ================================ 傘 ================================ */

/** これから12時間で傘がいるか。3サイトそれぞれの判定と多数決 */
@Composable
fun UmbrellaCard(results: Map<Source, SourceResult<Hourly>>) {
    val cs = MaterialTheme.colorScheme
    val wx = LocalWx.current
    val now = LocalDateTime.now(JST)
    val verdicts: Map<Source, UmbrellaVerdict> = okPoints(results).mapNotNull { (s, pts) -> Umbrella.judge(pts, now)?.let { s to it } }.toMap()
    val level = Umbrella.consensus(verdicts.values) ?: return
    val agree = verdicts.values.count { it.level == level }
    val start = verdicts.values.filter { it.level == level }.mapNotNull { it.from }.minOrNull()
    val wet = level != UmbrellaLevel.NONE

    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (wet) wx.rain.copy(alpha = 0.16f) else cs.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Umbrella, null, tint = if (wet) wx.rain else cs.onSurfaceVariant) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(level.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    listOfNotNull(
                        "${verdicts.size}サイト中${agree}つ",
                        if (wet) start?.let { "${whenText(it)}ごろから雨" } else "これから${Umbrella.HOURS}時間は雨の予報なし",
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                )
            }
        }
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            app.sorakurabe.data.ACTIVE_SOURCES.filter { s ->
                !(s == Source.SORAKURABE_AI && (results[s] as? SourceResult.Failed)?.error == "DISABLED")
            }.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pair.forEach { s ->
                        val v = verdicts[s]
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerLow).padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SourceMark(s, 7.dp); Spacer(Modifier.width(5.dp))
                                Text(s.label, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    when (v?.level) { UmbrellaLevel.NEED -> "必要"; UmbrellaLevel.FOLD -> "折りたたみ"; UmbrellaLevel.NONE -> "不要"; null -> "—" },
                                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                                    color = if (v != null && v.level != UmbrellaLevel.NONE) wx.rain else cs.onSurface,
                                )
                                val detail = v?.let {
                                    listOfNotNull(
                                        it.from?.takeIf { _ -> it.level != UmbrellaLevel.NONE }?.let { t -> whenText(t) + "〜" },
                                        it.maxPop?.takeIf { p -> p > 0 }?.let { p -> "$p%" },
                                        it.maxMm?.takeIf { m -> m > 0 }?.let { m -> "${fmt1(m)}mm" },
                                    ).joinToString(" ")
                                }
                                if (!detail.isNullOrEmpty()) Text(detail, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/* ================================ 洗濯物 ================================ */

/**
 * 干す時間をスライダーで選ぶと、何時に乾くか（乾かないか、雨に当たるか）を出す。
 * ウェザーニュースは公式の「お洗濯情報」の結果そのもの。Yahoo・tenki.jp は各サイトの気温・湿度から、
 * ウェザーニュース公式に合わせた式（Laundry）で計算する。
 */
@Composable
fun LaundryCard(results: Map<Source, SourceResult<Hourly>>, city: City, obsHumidity: Double?) {
    val cs = MaterialTheme.colorScheme
    val wx = LocalWx.current
    val bySource = okPoints(results)
    if (bySource.isEmpty()) return
    val now = LocalDateTime.now(JST).truncatedTo(ChronoUnit.HOURS)
    var kindName by rememberSaveable { mutableStateOf(WashKind.NORMAL.name) }
    val kind = WashKind.valueOf(kindName)
    // ウェザーニュース公式（取れなければ null で、自前の計算にする）
    val plan by produceState<WashPlan?>(null, city.lat, city.lon, kind) {
        value = runCatching { WashRepository.load(city.lat, city.lon, kind) }.getOrNull()
    }

    // 干し始めの候補：「今」から24時間先まで1時間刻みで連続表示（夜間に今→朝へ飛ばない）
    val last = bySource.values.mapNotNull { pts -> pts.maxOfOrNull { it.time } }.maxOrNull() ?: return
    val starts = generateSequence(now) { it.plusHours(1) }
        .takeWhile { !it.isAfter(last.minusHours(3)) && it.isBefore(now.plusHours(25)) }
        .toList()
    if (starts.isEmpty()) return
    val defaultIdx = 0
    var pos by rememberSaveable(city.id, now) { mutableFloatStateOf(defaultIdx.toFloat()) }
    val idx = pos.roundToInt().coerceIn(0, starts.lastIndex)
    val start = starts[idx]

    val sunCache = remember(city.lat, city.lon) { HashMap<LocalDate, SunTimes>() }
    val sunOf: (LocalDate) -> SunTimes = { d -> sunCache.getOrPut(d) { Sun.times(d, city.lat, city.lon) } }
    val humMap = remember(bySource) {
        listOf(Source.YAHOO, Source.TENKI, Source.SORAKURABE_AI).flatMap { bySource[it].orEmpty() }
            .filter { it.humidity != null }.groupBy { it.time }.mapValues { (_, v) -> v.mapNotNull { it.humidity }.average().roundToInt() }
    }
    val official = plan?.resultAt(start, Laundry.limitOf(start, sunOf))
    val res: Map<Source, DryResult> = bySource.mapNotNull { (s, pts) ->
        if (s == Source.WEATHERNEWS && official != null) return@mapNotNull s to official
        Laundry.simulate(pts, start, sunOf, kind) { t -> plan?.humidity?.get(t) ?: humMap[t] ?: obsHumidity?.roundToInt() }?.let { s to it }
    }.toMap()

    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            val (title, sub, good) = laundryHeadline(res, start)
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (good) Color(0xFF2E7D32).copy(alpha = 0.14f) else cs.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Checkroom, null, tint = if (good) Color(0xFF2E7D32) else cs.onSurfaceVariant) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("洗濯物の乾き予想", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
        // 干す時間と洗濯物の種類
        Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("干す時間", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text(
                (if (start == now) "今（${start.hour}時）" else whenText(start)), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold, color = cs.primary,
            )
            Spacer(Modifier.weight(1f))
            Row(Modifier.clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest).padding(2.dp)) {
                WashKind.entries.forEach { k ->
                    val sel = k == kind
                    Box(
                        Modifier.clip(RoundedCornerShape(8.dp)).background(if (sel) cs.primary else Color.Transparent)
                            .clickable { kindName = k.name }.padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(k.label, style = MaterialTheme.typography.labelMedium, color = if (sel) cs.onPrimary else cs.onSurfaceVariant)
                    }
                }
            }
        }
        Slider(
            value = pos, onValueChange = { pos = it }, onValueChangeFinished = { pos = idx.toFloat() },
            valueRange = 0f..starts.lastIndex.toFloat().coerceAtLeast(1f),
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(if (starts.first() == now) "今(${now.hour}時)" else whenText(starts.first()), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(whenText(starts.last()), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
        // サイトごと
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            app.sorakurabe.data.ACTIVE_SOURCES.filter { s ->
                !(s == Source.SORAKURABE_AI && (results[s] as? SourceResult.Failed)?.error == "DISABLED")
            }.forEach { s ->
                val r = res[s]
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(104.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SourceMark(s, 8.dp); Spacer(Modifier.width(4.dp))
                            Text(s.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        Text(
                            when {
                                s == Source.WEATHERNEWS && official != null -> "公式"
                                s == Source.SORAKURABE_AI -> "AI学習"
                                else -> "計算"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                s == Source.WEATHERNEWS && official != null -> cs.primary
                                s == Source.SORAKURABE_AI -> wx.source(Source.SORAKURABE_AI)
                                else -> cs.outline
                            },
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                    val pct = when (r) { is DryResult.Dry -> 100; is DryResult.Rain -> r.percent; is DryResult.NotDry -> r.percent; null -> 0 }
                    val barColor = when (r) { is DryResult.Dry -> Color(0xFF2E7D32); is DryResult.Rain -> wx.rain; else -> cs.tertiary }
                    Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(cs.surfaceContainerHighest)) {
                        if (pct > 0) Box(Modifier.fillMaxWidth(pct / 100f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(barColor))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        when (r) {
                            is DryResult.Dry -> "${clock(r.at)} 乾く"
                            is DryResult.Rain -> "${whenText(r.at)} 雨"
                            is DryResult.NotDry -> "${wari(r.percent)}まで"
                            null -> "データなし"
                        },
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        color = when (r) { is DryResult.Dry -> cs.onSurface; is DryResult.Rain -> wx.rain; else -> cs.onSurfaceVariant },
                        softWrap = false,
                        maxLines = 1,
                        modifier = Modifier.widthIn(min = 96.dp),
                    )
                }
                // 乾かない・雨のときは補足（干したままならいつ乾くか など）
                val note = when (r) {
                    is DryResult.Dry -> if (r.rainRisk) "乾くまでに雨の可能性あり" else null
                    is DryResult.NotDry -> (if (r.rainRisk) "雨の可能性あり · " else "") + when {
                        r.laterDry != null -> "干したままなら${clock(r.laterDry)}ごろ乾く"
                        r.laterRain != null -> "干したままだと${whenText(r.laterRain)}に雨"
                        else -> "予報の範囲（${Laundry.KEEP_HOURS}時間）では乾かない"
                    }
                    is DryResult.Rain -> if (r.at == start) "干す時間に雨の予報" else "雨が降るまでに${wari(r.percent)}乾く"
                    else -> null
                }
                note?.let {
                    Text(
                        it, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(start = 62.dp, top = 2.dp),
                    )
                }
            }
        }
        Text(
            "「公式」はウェザーニュースのお洗濯情報そのもの。「計算」は各サイトの気温・湿度から、ウェザーニュース公式に合わせた式でアプリが計算した目安です。「6割」は乾き具合（10割で乾く）。日没の1時間後までに乾くかを見て、乾かないときは干したままの場合も出します。",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp),
        )
    }
}

/** 見出し：いちばん多い結果（同数なら悪い方）。(タイトル, 補足, 良い結果か) */
private fun laundryHeadline(res: Map<Source, DryResult>, start: LocalDateTime): Triple<String, String, Boolean> {
    if (res.isEmpty()) return Triple("計算できません", "この時間の予報がありません", false)
    val dry = res.values.filterIsInstance<DryResult.Dry>()
    val rain = res.values.filterIsInstance<DryResult.Rain>()
    val notDry = res.values.filterIsInstance<DryResult.NotDry>()
    val n = res.size
    return when {
        // 全ソースで乾く・乾かない・雨がバラバラ
        n >= 3 && maxOf(dry.size, rain.size, notDry.size) == 1 ->
            Triple("各社で予報が割れています", "乾く・乾かない・雨と予報が一致していません", false)
        rain.size >= dry.size && rain.size >= notDry.size && rain.isNotEmpty() -> {
            val t = rain.minOf { it.at }
            Triple("${whenText(t)}ごろ雨に当たりそう", "${n}サイト中${rain.size}つが乾く前に雨の予報", false)
        }
        notDry.size >= dry.size && notDry.isNotEmpty() -> {
            val best = notDry.maxOf { it.percent }
            val later = notDry.mapNotNull { it.laterDry }.sorted()
            val sub = if (later.isNotEmpty()) "暗くなるまでに最大${wari(best)} · 干したままなら${clock(later[later.size / 2])}ごろ"
            else "暗くなるまでに最大${wari(best)}（${n}サイト中${notDry.size}つ）"
            Triple("暗くなるまでに乾かなさそう", sub, false)
        }
        else -> {
            val times = dry.map { it.at }.sorted()
            val mid = times[times.size / 2]
            val h = Duration.between(start, mid).toMinutes() / 60.0
            Triple("${clock(mid)}ごろ乾きそう", "${n}サイト中${dry.size}つ · 干してから約${fmt1((h * 2).roundToInt() / 2.0)}時間", true)
        }
    }
}
