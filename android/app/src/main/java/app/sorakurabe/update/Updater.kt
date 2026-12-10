package app.sorakurabe.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * アプリ内アップデート。VPS に置いた version.json を見て、新しい版があれば APK を落として入れる。
 *   https://133-242-172-99.sslip.io/sorakurabe/version.json
 *   {"versionCode":9,"versionName":"4.2.0","apk":"SoraKurabe-4.2.0.apk","sha256":"…","size":123,"notes":"…"}
 * APK は同じデバッグ鍵で署名しているので上書きインストールできる。
 */
object Updater {
    const val BASE = "https://133-242-172-99.sslip.io/sorakurabe/"

    data class Release(val code: Long, val name: String, val apk: String, val sha256: String?, val size: Long, val notes: String)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float) : State
        /** ダウンロード済み。インストールの確認画面を出したところ */
        data class Installing(val release: Release) : State
        /** 「この提供元のアプリを許可」がオフ */
        data class NeedPermission(val release: Release) : State
        data class Failed(val message: String, val release: Release?) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    fun currentCode(ctx: Context): Long =
        PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0))

    fun currentName(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""

    /** 新しい版を確かめる。[quiet] なら失敗しても状態を Idle に戻すだけ（起動時の自動チェック用） */
    suspend fun check(ctx: Context, quiet: Boolean = false) {
        val now = _state.value
        if (now is State.Downloading || now is State.Installing) return
        _state.value = State.Checking
        _state.value = runCatching {
            val r = fetchLatest()
            if (r.code > currentCode(ctx) && r.apk.isNotEmpty()) State.Available(r) else if (quiet) State.Idle else State.UpToDate
        }.getOrElse { if (quiet) State.Idle else State.Failed("更新情報を取得できませんでした", null) }
    }

    fun dismiss() {
        if (_state.value !is State.Downloading) _state.value = State.Idle
    }

    private suspend fun fetchLatest(): Release = withContext(Dispatchers.IO) {
        val conn = URL(BASE + "version.json?t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000; conn.readTimeout = 10_000
            conn.useCaches = false
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            val o = JSONObject(conn.inputStream.use { String(it.readBytes()) })
            Release(
                code = o.getLong("versionCode"),
                name = o.optString("versionName"),
                apk = o.optString("apk"),
                sha256 = o.optString("sha256").ifEmpty { null },
                size = o.optLong("size"),
                notes = o.optString("notes"),
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun apkFile(ctx: Context, r: Release) = File(File(ctx.cacheDir, "update").apply { mkdirs() }, "SoraKurabe-${r.code}.apk")

    /** ダウンロードしてインストール画面を出す（済んでいれば再ダウンロードしない） */
    suspend fun downloadAndInstall(ctx: Context, r: Release) {
        val app = ctx.applicationContext
        if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            _state.value = State.NeedPermission(r)
            return
        }
        val file = apkFile(app, r)
        try {
            if (!(file.exists() && verify(file, r))) {
                _state.value = State.Downloading(r, 0f)
                download(r, file) { p -> _state.value = State.Downloading(r, p) }
                if (!verify(file, r)) { file.delete(); error("ダウンロードしたファイルが壊れています") }
            }
            _state.value = State.Installing(r)
            install(app, file)
        } catch (e: Exception) {
            _state.value = State.Failed(e.message ?: "更新に失敗しました", r)
        }
    }

    private suspend fun download(r: Release, to: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val conn = URL(BASE + r.apk).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000; conn.readTimeout = 30_000
            if (conn.responseCode !in 200..299) error("ダウンロードできませんでした（HTTP ${conn.responseCode}）")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: r.size
            val tmp = File(to.parentFile, to.name + ".part")
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastShown = -1
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastShown) { lastShown = pct; onProgress(pct / 100f) }
                        }
                    }
                }
            }
            if (!tmp.renameTo(to)) { to.delete(); tmp.renameTo(to) }
        } finally {
            conn.disconnect()
        }
    }

    private fun verify(f: File, r: Release): Boolean {
        val want = r.sha256 ?: return f.length() > 0
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }.equals(want, ignoreCase = true)
    }

    /** PackageInstaller のセッションで入れる。確認画面は InstallReceiver が開く */
    private fun install(ctx: Context, file: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(ctx, InstallReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(ctx, id, intent, flags).intentSender)
        }
    }

    /** 「この提供元のアプリを許可」の設定画面 */
    fun openInstallSettings(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    internal fun onInstallResult(ctx: Context, status: Int, message: String?) {
        val r = (_state.value as? State.Installing)?.release
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> _state.value = State.Idle // 入れ替わるとアプリは再起動される
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = r?.let { State.Available(it) } ?: State.Idle
            else -> {
                _state.value = State.Failed("インストールできませんでした" + (message?.let { "（$it）" } ?: ""), r)
                Toast.makeText(ctx, "ソラクラベの更新に失敗しました", Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** インストールの途中経過。ユーザーの確認が要るときは確認画面を開く */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_INTENT)
            confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { ctx.startActivity(it) }
            return
        }
        Updater.onInstallResult(ctx, status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}
