package app.sorakurabe.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.sorakurabe.R
import app.sorakurabe.data.CityPrefs
import app.sorakurabe.data.NowcastRepository
import app.sorakurabe.data.RainPoint
import app.sorakurabe.ui.MainActivity
import app.sorakurabe.widget.WidgetRenderer
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * 雨の通知。15分ごとに気象庁ナウキャストで選択中の地域を調べ、
 * 今は降っていなくて30分以内に降り出しそうなら知らせる（同じ雨で何度も鳴らさない）。
 * ついでにホーム画面のウィジェットも更新する。
 */
object RainAlert {
    private const val WORK = "rain-check"
    private const val CHANNEL = "rain"
    private const val KEY_ON = "rain_notify"
    private const val KEY_LAST = "rain_notified_at"
    private val HHMM = DateTimeFormatter.ofPattern("H:mm")

    fun isOn(ctx: Context) = CityPrefs.prefs(ctx).getBoolean(KEY_ON, false)

    fun setOn(ctx: Context, on: Boolean) {
        CityPrefs.prefs(ctx).edit().putBoolean(KEY_ON, on).apply()
        schedule(ctx)
    }

    /** 通知かウィジェットのどちらかが使われていれば定期チェックを動かす */
    fun schedule(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        if (!isOn(ctx) && !WidgetRenderer.hasWidgets(ctx)) {
            wm.cancelUniqueWork(WORK); return
        }
        val req = PeriodicWorkRequestBuilder<RainWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    /** 降り出し（今は雨なし → 30分以内に雨）を探す */
    fun onset(points: List<RainPoint>, nowIndex: Int): RainPoint? {
        if ((points.getOrNull(nowIndex)?.mmh ?: 0.0) > 0) return null
        return points.drop(nowIndex + 1).take(6).firstOrNull { (it.mmh ?: 0.0) > 0 }
    }

    suspend fun check(ctx: Context) {
        if (!isOn(ctx)) return
        val city = CityPrefs.current(ctx)
        val n = NowcastRepository.load(city)
        val start = onset(n.points, n.nowIndex) ?: return
        val p = CityPrefs.prefs(ctx)
        if (System.currentTimeMillis() - p.getLong(KEY_LAST, 0) < 90 * 60_000L) return // 同じ雨で何度も鳴らさない
        val max = n.points.drop(n.nowIndex + 1).maxOf { it.mmh ?: 0.0 }
        notify(ctx, "${city.name}で雨が降り出しそうです", "${start.time.format(HHMM)}ごろから${strength(max)}の予報（気象庁ナウキャスト）")
        p.edit().putLong(KEY_LAST, System.currentTimeMillis()).apply()
    }

    private fun strength(mmh: Double) = when {
        mmh < 1 -> "ごく弱い雨"; mmh < 5 -> "弱い雨"; mmh < 10 -> "雨"; mmh < 20 -> "やや強い雨"
        mmh < 30 -> "強い雨"; mmh < 50 -> "激しい雨"; else -> "非常に激しい雨"
    }

    private fun notify(ctx: Context, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.channel_rain), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(ctx).notify(1, n)
    }
}

class RainWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        runCatching { WidgetRenderer.updateAll(applicationContext) }
        runCatching { RainAlert.check(applicationContext) }
        return Result.success()
    }
}
