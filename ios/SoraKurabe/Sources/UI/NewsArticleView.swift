import SwiftUI
import WebKit

public struct NewsArticleView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL

    let item: NewsItem

    @State private var article: NewsArticle? = nil
    @State private var errorMessage: String? = nil
    @State private var webLoading: Bool = true

    public init(item: NewsItem) {
        self.item = item
    }

    private var sourceLabel: String {
        item.source == "weathernews" ? "ウェザーニュース" : "tenki.jp"
    }

    public var body: some View {
        NavigationStack {
            ZStack {
                if let err = errorMessage {
                    VStack(spacing: 12) {
                        Text("記事を読み込めませんでした")
                            .font(.headline)
                        Text(err)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                        HStack(spacing: 12) {
                            Button("再試行") {
                                Task { await loadArticle(force: true) }
                            }
                            .buttonStyle(.borderedProminent)

                            if let u = URL(string: item.url) {
                                Button("元記事を開く") { openURL(u) }
                                    .buttonStyle(.bordered)
                            }
                        }
                    }
                    .padding(24)
                } else if let loaded = article {
                    ArticleWebView(
                        html: loaded.html,
                        baseURL: URL(string: loaded.baseUrl),
                        onFinish: { webLoading = false },
                        onOpenExternal: { url in openURL(url) }
                    )
                    .ignoresSafeArea(edges: .bottom)

                    if webLoading {
                        ProgressView()
                    }
                } else {
                    ProgressView("記事を読み込み中...")
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("閉じる") { dismiss() }
                }
                ToolbarItem(placement: .principal) {
                    VStack(spacing: 1) {
                        Text(article?.title ?? item.title)
                            .font(.subheadline.weight(.semibold))
                            .lineLimit(1)
                        Text(sourceLabel)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    if let u = URL(string: item.url) {
                        Button("元記事") { openURL(u) }
                            .font(.subheadline)
                    }
                }
            }
            .task {
                await loadArticle(force: false)
            }
        }
    }

    private func loadArticle(force: Bool) async {
        errorMessage = nil
        webLoading = true
        do {
            article = try await NewsArticleRepository.load(item: item, force: force)
        } catch {
            errorMessage = WeatherRepository.friendlyError(error)
            webLoading = false
        }
    }
}

private struct ArticleWebView: UIViewRepresentable {
    let html: String
    let baseURL: URL?
    let onFinish: () -> Void
    let onOpenExternal: (URL) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(baseURL: baseURL, onFinish: onFinish, onOpenExternal: onOpenExternal)
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.defaultWebpagePreferences.allowsContentJavaScript = true
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        let wv = WKWebView(frame: .zero, configuration: config)
        wv.navigationDelegate = context.coordinator
        wv.isOpaque = false
        wv.backgroundColor = .systemBackground
        wv.loadHTMLString(html, baseURL: baseURL)
        context.coordinator.loadedHTML = html
        return wv
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {
        if context.coordinator.loadedHTML != html {
            context.coordinator.loadedHTML = html
            uiView.loadHTMLString(html, baseURL: baseURL)
        }
    }

    final class Coordinator: NSObject, WKNavigationDelegate {
        let baseURL: URL?
        let onFinish: () -> Void
        let onOpenExternal: (URL) -> Void
        var loadedHTML: String = ""

        init(baseURL: URL?, onFinish: @escaping () -> Void, onOpenExternal: @escaping (URL) -> Void) {
            self.baseURL = baseURL
            self.onFinish = onFinish
            self.onOpenExternal = onOpenExternal
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            onFinish()
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction,
            decisionHandler: @escaping @MainActor (WKNavigationActionPolicy) -> Void
        ) {
            if navigationAction.navigationType == .linkActivated,
               let url = navigationAction.request.url,
               let scheme = url.scheme?.lowercased(),
               (scheme == "http" || scheme == "https") {
                onOpenExternal(url)
                decisionHandler(.cancel)
                return
            }
            decisionHandler(.allow)
        }
    }
}
