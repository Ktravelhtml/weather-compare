@file:OptIn(ExperimentalMaterial3Api::class)

package app.sorakurabe.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.sorakurabe.data.NewsArticle
import app.sorakurabe.data.NewsArticleRepository
import app.sorakurabe.data.NewsItem

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun NewsArticleDialog(
    item: NewsItem,
    onClose: () -> Unit,
) {
    val uri = LocalUriHandler.current
    var article by remember(item.url) { mutableStateOf<NewsArticle?>(null) }
    var error by remember(item.url) { mutableStateOf<String?>(null) }
    var webLoading by remember(item.url) { mutableStateOf(true) }
    var retryKey by remember(item.url) { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(item.url, retryKey) {
        article = null
        error = null
        webLoading = true
        runCatching { NewsArticleRepository.load(item, force = retryKey > 0) }
            .onSuccess { article = it }
            .onFailure {
                error = it.message ?: "記事を読み込めませんでした"
                webLoading = false
            }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                loadUrl("about:blank")
                destroy()
            }
            webViewRef = null
        }
    }

    val srcLabel = if (item.source == "weathernews") "ウェザーニュース" else "tenki.jp"

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BackHandler(onBack = onClose)
        Surface(Modifier.fillMaxSize()) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(onClick = onClose) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "閉じる")
                            }
                        },
                        title = {
                            Column {
                                Text(
                                    article?.title ?: item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    srcLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        actions = {
                            TextButton(onClick = { uri.openUri(item.url) }) {
                                Text("元記事")
                            }
                        },
                    )
                },
            ) { pad ->
                Box(Modifier.padding(pad).fillMaxSize()) {
                    when {
                        error != null -> {
                            Column(
                                Modifier.align(Alignment.Center).padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("記事を読み込めませんでした", style = MaterialTheme.typography.titleMedium)
                                Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { retryKey++ }) { Text("再試行") }
                                    TextButton(onClick = { uri.openUri(item.url) }) { Text("元記事を開く") }
                                }
                            }
                        }
                        article != null -> {
                            val loaded = article!!
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    WebView(ctx).apply {
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        settings.mediaPlaybackRequiresUserGesture = false
                                        settings.loadsImagesAutomatically = true
                                        webChromeClient = WebChromeClient()
                                        webViewClient = object : WebViewClient() {
                                            override fun onPageFinished(view: WebView?, url: String?) {
                                                webLoading = false
                                            }
                                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                                val target = request?.url ?: return false
                                                val scheme = target.scheme?.lowercase()
                                                if (scheme == "http" || scheme == "https") {
                                                    if (target.toString() == loaded.baseUrl) return false
                                                    runCatching {
                                                        ctx.startActivity(Intent(Intent.ACTION_VIEW, target))
                                                    }
                                                    return true
                                                }
                                                return false
                                            }
                                        }
                                        loadDataWithBaseURL(loaded.baseUrl, loaded.html, "text/html", "UTF-8", null)
                                        webViewRef = this
                                    }
                                },
                                update = { wv ->
                                    webViewRef = wv
                                },
                            )
                            if (webLoading) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                            }
                        }
                        else -> {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                    }
                }
            }
        }
    }
}
