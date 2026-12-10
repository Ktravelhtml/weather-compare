package app.sorakurabe.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.sorakurabe.update.Updater
import kotlinx.coroutines.launch

/** 新しい版があるときに画面上部に出す帯 */
@Composable
fun UpdateBanner(state: Updater.State) {
    val release = when (state) {
        is Updater.State.Available -> state.release
        is Updater.State.Downloading -> state.release
        is Updater.State.Installing -> state.release
        is Updater.State.NeedPermission -> state.release
        is Updater.State.Failed -> state.release
        else -> null
    } ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme

    Card(
        colors = CardDefaults.cardColors(containerColor = cs.secondaryContainer, contentColor = cs.onSecondaryContainer),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.SystemUpdate, null, Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "新しいバージョン ${release.name}",
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                    )
                    Text(
                        when (state) {
                            is Updater.State.Downloading -> "ダウンロード中… ${(state.progress * 100).toInt()}%"
                            is Updater.State.Installing -> "インストールの確認画面を開いています"
                            is Updater.State.NeedPermission -> "設定で「この提供元のアプリを許可」をオンにして戻ってください"
                            is Updater.State.Failed -> state.message
                            else -> release.notes.ifEmpty { "今のバージョン ${Updater.currentName(ctx)}" }
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (state is Updater.State.Downloading) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth().padding(end = 6.dp))
                Spacer(Modifier.height(4.dp))
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    if (state !is Updater.State.Installing) TextButton(onClick = Updater::dismiss) { Text("あとで") }
                    when (state) {
                        is Updater.State.NeedPermission -> Button(onClick = { Updater.openInstallSettings(ctx) }) { Text("設定を開く") }
                        is Updater.State.Installing -> TextButton(onClick = { scope.launch { Updater.downloadAndInstall(ctx, release) } }) { Text("もう一度") }
                        else -> Button(onClick = { scope.launch { Updater.downloadAndInstall(ctx, release) } }) {
                            Text(if (state is Updater.State.Failed) "再試行" else "更新する")
                        }
                    }
                }
            }
        }
    }
}
