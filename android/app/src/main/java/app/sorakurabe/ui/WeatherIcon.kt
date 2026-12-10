package app.sorakurabe.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.sorakurabe.data.Join
import app.sorakurabe.data.WeatherClassifier
import app.sorakurabe.data.Wx
import app.sorakurabe.data.WxIcon
import kotlin.math.cos
import kotlin.math.sin

/** 横長タイルの縦横比（幅 = 高さ × ASPECT） */
const val ICON_ASPECT = 1.36f

private val WHITE = Color.White

/** 天気ごとのタイル色 */
private fun Wx.tile(): Color = when (this) {
    Wx.SUN -> Color(0xFFFF8A00)
    Wx.HOT -> Color(0xFFE53125)
    Wx.CLOUD -> Color(0xFF9AA1AB)
    Wx.FOG -> Color(0xFFAEB6C0)
    Wx.LIGHT_RAIN -> Color(0xFF4AA3FF)
    Wx.RAIN -> Color(0xFF1E88F0)
    Wx.HEAVY_RAIN -> Color(0xFF1B4E9E)
    Wx.SLEET -> Color(0xFF5E8FD6)
    Wx.SNOW -> Color(0xFF86BDF2)
    Wx.HEAVY_SNOW -> Color(0xFF4A7FC2)
    Wx.THUNDER -> Color(0xFF55459A)
}

/** 天気の文言からアイコンを描く（文字は出さない。読み上げ用に文言を付ける） */
@Composable
fun WeatherIcon(text: String?, height: Dp, modifier: Modifier = Modifier) {
    val icon = remember(text) { WeatherClassifier.classify(text) }
    val gap = MaterialTheme.colorScheme.surfaceContainerLowest
    val empty = MaterialTheme.colorScheme.surfaceVariant
    Canvas(
        modifier.size(height * ICON_ASPECT, height).semantics { contentDescription = text.orEmpty() },
    ) {
        if (icon == null) {
            drawRoundRect(empty, cornerRadius = CornerRadius(size.height * 0.16f))
        } else {
            drawWeather(icon, gap)
        }
    }
}

@Composable
fun WeatherIconBox(text: String?, height: Dp, modifier: Modifier = Modifier) =
    Box(modifier) { WeatherIcon(text, height) }

fun DrawScope.drawWeather(icon: WxIcon, gap: Color) {
    val w = size.width
    val h = size.height
    val tile = Path().apply { addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(h * 0.16f))) }

    clipPath(tile) {
        when (icon.join) {
            Join.NONE -> {
                drawRect(icon.main.tile())
                glyph(icon.main, Offset(w * 0.5f, h * 0.5f), h * 0.92f)
            }

            Join.SOMETIMES -> {
                val sub = icon.sub ?: icon.main
                drawRect(icon.main.tile())
                glyph(icon.main, Offset(w * 0.33f, h * 0.4f), h * 0.86f)
                // 右下の差し込み（左辺を斜めに）
                val inset = Path().apply {
                    moveTo(w * 0.57f, h * 0.47f)
                    lineTo(w * 1.02f, h * 0.47f)
                    lineTo(w * 1.02f, h * 1.02f)
                    lineTo(w * 0.47f, h * 1.02f)
                    close()
                }
                drawPath(inset, gap, style = Stroke(width = h * 0.07f, join = StrokeJoin.Round))
                drawPath(inset, sub.tile())
                clipPath(inset) { glyph(sub, Offset(w * 0.77f, h * 0.75f), h * 0.5f) }
            }

            Join.LATER -> {
                val sub = icon.sub ?: icon.main
                drawRect(gap)
                val left = Path().apply {
                    moveTo(0f, 0f); lineTo(w * 0.46f, 0f); lineTo(w * 0.58f, h * 0.5f)
                    lineTo(w * 0.46f, h); lineTo(0f, h); close()
                }
                val right = Path().apply {
                    moveTo(w * 0.52f, 0f); lineTo(w, 0f); lineTo(w, h)
                    lineTo(w * 0.52f, h); lineTo(w * 0.64f, h * 0.5f); close()
                }
                drawPath(left, icon.main.tile())
                drawPath(right, sub.tile())
                clipPath(left) { glyph(icon.main, Offset(w * 0.25f, h * 0.5f), h * 0.66f) }
                clipPath(right) { glyph(sub, Offset(w * 0.8f, h * 0.5f), h * 0.66f) }
            }
        }
    }
}

/* ---------------------------- 図柄（白） ---------------------------- */

private fun DrawScope.glyph(wx: Wx, c: Offset, s: Float) {
    when (wx) {
        Wx.SUN -> sun(c, s)
        Wx.HOT -> hotSun(c, s)
        Wx.CLOUD -> cloud(Offset(c.x, c.y + s * 0.04f), s)
        Wx.FOG -> fog(c, s)
        Wx.LIGHT_RAIN -> {
            cloud(Offset(c.x, c.y - s * 0.12f), s * 0.86f)
            drops(c, s, rows = listOf(listOf(-0.1f, 0.12f)))
        }
        Wx.RAIN -> {
            cloud(Offset(c.x, c.y - s * 0.14f), s * 0.86f)
            drops(c, s, rows = listOf(listOf(-0.2f, 0f, 0.2f), listOf(-0.1f, 0.1f)))
        }
        Wx.HEAVY_RAIN -> {
            cloud(Offset(c.x, c.y - s * 0.16f), s * 0.86f)
            streaks(c, s)
        }
        Wx.SLEET -> {
            cloud(Offset(c.x, c.y - s * 0.14f), s * 0.86f)
            drops(c, s, rows = listOf(listOf(-0.16f)))
            flakes(c, s, xs = listOf(0.12f), y = 0.2f)
            flakes(c, s, xs = listOf(-0.02f), y = 0.33f)
        }
        Wx.SNOW -> snowman(c, s)
        Wx.HEAVY_SNOW -> {
            cloud(Offset(c.x, c.y - s * 0.16f), s * 0.86f)
            flakes(c, s, xs = listOf(-0.22f, 0f, 0.22f), y = 0.2f)
            flakes(c, s, xs = listOf(-0.11f, 0.11f), y = 0.33f)
        }
        Wx.THUNDER -> {
            cloud(Offset(c.x, c.y - s * 0.14f), s * 0.86f)
            bolt(c, s)
        }
    }
}

private fun DrawScope.sun(c: Offset, s: Float) {
    val r = s * 0.17f
    drawCircle(WHITE, r, c)
    val stroke = s * 0.065f
    for (i in 0 until 8) {
        val a = Math.toRadians(i * 45.0)
        val r1 = r * 1.55f
        val r2 = r * 2.1f
        drawLine(
            WHITE,
            Offset(c.x + (cos(a) * r1).toFloat(), c.y + (sin(a) * r1).toFloat()),
            Offset(c.x + (cos(a) * r2).toFloat(), c.y + (sin(a) * r2).toFloat()),
            strokeWidth = stroke, cap = StrokeCap.Round,
        )
    }
}

/** 猛暑: 光線をくの字に曲げて、ぎらつきを出す */
private fun DrawScope.hotSun(c: Offset, s: Float) {
    val r = s * 0.17f
    drawCircle(WHITE, r, c)
    val stroke = s * 0.07f
    for (i in 0 until 8) {
        rotate(i * 45f + 10f, c) {
            val p = Path().apply {
                moveTo(c.x + r * 1.5f, c.y - r * 0.25f)
                lineTo(c.x + r * 1.95f, c.y - r * 0.25f)
                lineTo(c.x + r * 2.15f, c.y + r * 0.2f)
            }
            drawPath(p, WHITE, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private fun DrawScope.cloud(c: Offset, s: Float) {
    // 3つの円と丸い底でできた雲
    drawCircle(WHITE, s * 0.2f, Offset(c.x + s * 0.03f, c.y - s * 0.07f))
    drawCircle(WHITE, s * 0.14f, Offset(c.x - s * 0.19f, c.y + s * 0.02f))
    drawCircle(WHITE, s * 0.12f, Offset(c.x + s * 0.24f, c.y + s * 0.04f))
    drawRoundRect(
        WHITE,
        topLeft = Offset(c.x - s * 0.33f, c.y),
        size = Size(s * 0.69f, s * 0.16f),
        cornerRadius = CornerRadius(s * 0.08f),
    )
}

private fun DrawScope.drops(c: Offset, s: Float, rows: List<List<Float>>) {
    rows.forEachIndexed { row, xs ->
        val y = c.y + s * (0.17f + row * 0.15f)
        xs.forEach { dx -> drop(Offset(c.x + s * dx, y), s * 0.05f) }
    }
}

/** しずく（下が丸い） */
private fun DrawScope.drop(bottom: Offset, r: Float) {
    val p = Path().apply {
        moveTo(bottom.x, bottom.y - r * 2.4f)
        cubicTo(bottom.x + r * 0.3f, bottom.y - r * 1.4f, bottom.x + r, bottom.y - r * 0.6f, bottom.x + r, bottom.y)
        cubicTo(bottom.x + r, bottom.y + r * 1.3f, bottom.x - r, bottom.y + r * 1.3f, bottom.x - r, bottom.y)
        cubicTo(bottom.x - r, bottom.y - r * 0.6f, bottom.x - r * 0.3f, bottom.y - r * 1.4f, bottom.x, bottom.y - r * 2.4f)
        close()
    }
    drawPath(p, WHITE)
}

private fun DrawScope.streaks(c: Offset, s: Float) {
    val stroke = s * 0.05f
    listOf(-0.24f, -0.08f, 0.08f, 0.24f).forEachIndexed { i, dx ->
        val x = c.x + s * dx
        val y = c.y + s * (0.12f + (i % 2) * 0.04f)
        drawLine(WHITE, Offset(x + s * 0.05f, y), Offset(x - s * 0.05f, y + s * 0.26f), stroke, StrokeCap.Round)
    }
}

private fun DrawScope.flakes(c: Offset, s: Float, xs: List<Float>, y: Float) {
    xs.forEach { dx -> drawCircle(WHITE, s * 0.045f, Offset(c.x + s * dx, c.y + s * y)) }
}

private fun DrawScope.snowman(c: Offset, s: Float) {
    drawCircle(WHITE, s * 0.13f, Offset(c.x, c.y - s * 0.16f))
    drawCircle(WHITE, s * 0.19f, Offset(c.x, c.y + s * 0.13f))
}

private fun DrawScope.fog(c: Offset, s: Float) {
    val stroke = s * 0.07f
    listOf(-0.16f to 0.3f, 0f to 0.36f, 0.16f to 0.26f).forEachIndexed { i, (dy, half) ->
        val dx = if (i == 1) -0.04f else 0.04f
        drawLine(
            WHITE,
            Offset(c.x + s * (dx - half), c.y + s * dy),
            Offset(c.x + s * (dx + half), c.y + s * dy),
            stroke, StrokeCap.Round,
        )
    }
}

private fun DrawScope.bolt(c: Offset, s: Float) {
    val p = Path().apply {
        moveTo(c.x + s * 0.04f, c.y + s * 0.06f)
        lineTo(c.x - s * 0.1f, c.y + s * 0.26f)
        lineTo(c.x + s * 0.0f, c.y + s * 0.26f)
        lineTo(c.x - s * 0.06f, c.y + s * 0.42f)
        lineTo(c.x + s * 0.12f, c.y + s * 0.2f)
        lineTo(c.x + s * 0.02f, c.y + s * 0.2f)
        close()
    }
    drawPath(p, Color(0xFFFFD43B))
}
