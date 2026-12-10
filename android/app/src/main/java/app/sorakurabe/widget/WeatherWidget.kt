package app.sorakurabe.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.sorakurabe.R
import app.sorakurabe.data.CityPrefs
import app.sorakurabe.data.HERE_ID
import app.sorakurabe.data.JST
import app.sorakurabe.data.Source
import app.sorakurabe.data.SourceResult
import app.sorakurabe.data.WeatherClassifier
import app.sorakurabe.data.WeatherRepository
import app.sorakurabe.ui.MainActivity
import app.sorakurabe.ui.drawWeather
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** ホーム画面のウィジェット（今の気温・天気アイコン・今日の最高／最低の3サイトの幅） */
class WeatherWidget : AppWidgetProvider() {
    override fun onEnabled(context: Context) = app.sorakurabe.notify.RainAlert.schedule(context)
    override fun onDisabled(context: Context) = app.sorakurabe.notify.RainAlert.schedule(context)

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { WidgetRenderer.updateAll(context) } finally { pending.finish() }
        }
    }
}

object WidgetRenderer {
    private val HHMM = DateTimeFormatter.ofPattern("H:mm")

    fun hasWidgets(ctx: Context): Boolean = ids(ctx).isNotEmpty()

    private fun ids(ctx: Context) =
        AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, WeatherWidget::class.java))

    suspend fun updateAll(ctx: Context) {
        val ids = ids(ctx)
        if (ids.isEmpty()) return
        val city = CityPrefs.current(ctx)
        val views = RemoteViews(ctx.packageName, R.layout.widget_weather)
        views.setTextViewText(R.id.widget_place, (if (city.id == HERE_ID) "➤ " else "") + city.name)
        views.setOnClickPendingIntent(
            R.id.widget_root,
            PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        )
        val b = runCatching { withTimeout(25_000) { WeatherRepository.overview(city) } }.getOrNull()
        if (b != null) {
            val ok = Source.entries.associateWith { (b.results[it] as? SourceResult.Ok)?.data }
            val now = listOfNotNull(ok[Source.TENKI]?.current, ok[Source.WEATHERNEWS]?.current).firstOrNull { it.temp != null }
            val weather = listOfNotNull(ok[Source.WEATHERNEWS]?.current?.weather, ok[Source.TENKI]?.current?.weather).firstOrNull()
                ?: ok.values.firstNotNullOfOrNull { it?.days?.firstOrNull()?.weather }
            val todays = ok.values.mapNotNull { it?.days?.firstOrNull() }
            val highs = todays.mapNotNull { it.high }
            val lows = todays.mapNotNull { it.low }
            views.setTextViewText(R.id.widget_temp, now?.temp?.let { "${fmt(it)}°" } ?: "—")
            views.setTextViewText(R.id.widget_high, range(highs))
            views.setTextViewText(R.id.widget_low, range(lows))
            views.setTextViewText(R.id.widget_time, LocalTime.now(JST).format(HHMM) + " 更新")
            icon(ctx, weather)?.let { views.setImageViewBitmap(R.id.widget_icon, it) }
        } else {
            views.setTextViewText(R.id.widget_time, "取得できませんでした")
        }
        AppWidgetManager.getInstance(ctx).updateAppWidget(ids, views)
    }

    private fun fmt(v: Double) = if (v == v.roundToInt().toDouble()) v.roundToInt().toString() else "%.1f".format(v)

    private fun range(v: List<Int>) = when {
        v.isEmpty() -> "—"
        v.min() == v.max() -> "${v.min()}°"
        else -> "${v.min()}–${v.max()}°"
    }

    /** アプリと同じ天気アイコンをビットマップに描く */
    private fun icon(ctx: Context, text: String?): Bitmap? {
        val wx = WeatherClassifier.classify(text) ?: return null
        val d = ctx.resources.displayMetrics.density
        val h = (47 * d).roundToInt()
        val w = (h * 1.36f).roundToInt()
        val img = ImageBitmap(w, h)
        CanvasDrawScope().draw(Density(d), LayoutDirection.Ltr, Canvas(img), Size(w.toFloat(), h.toFloat())) {
            drawWeather(wx, Color(ctx.getColor(R.color.widget_bg)))
        }
        return img.asAndroidBitmap()
    }
}
