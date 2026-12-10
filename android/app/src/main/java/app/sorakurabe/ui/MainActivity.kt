package app.sorakurabe.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: WeatherViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { SoraTheme { App(vm) } }
        app.sorakurabe.notify.RainAlert.schedule(this)
        // 起動したら新しい版があるか確かめる（失敗しても何も出さない）
        if (savedInstanceState == null) lifecycleScope.launch { app.sorakurabe.update.Updater.check(this@MainActivity, quiet = true) }

        // 画面を表示している間だけ、10分たったら自動更新（30秒ごとに確認）
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    vm.refreshIfStale()
                    delay(30_000)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 「この提供元のアプリを許可」をオンにして戻ってきたら、そのまま更新を続ける
        val st = app.sorakurabe.update.Updater.state.value
        if (st is app.sorakurabe.update.Updater.State.NeedPermission &&
            (android.os.Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls())
        ) lifecycleScope.launch { app.sorakurabe.update.Updater.downloadAndInstall(this@MainActivity, st.release) }
    }
}
