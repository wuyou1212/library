import Foundation
import WebKit

/// 后台无头 WKWebView 引擎：
/// 1. 供 Legado `"webView": true` 书源与动态渲染页面抓取真实 DOM 并自动同步 Cookie；
/// 2. 供书源校验遇拦截时静默探活主页，杜绝误杀好源；
/// 3. 供影视放映室嗅探播放页里的 `.m3u8` / `.mp4` / `.flv` 真实音视频流地址及防盗链 Header。
final class HeadlessWebFetcher: NSObject {
    static let shared = HeadlessWebFetcher()

    struct WebFetchResult {
        let html: String
        let finalUrl: String
    }

    struct SniffedMediaResult {
        let streamUrl: String
        let headers: [String: String]
    }

    /// 无头加载指定网页并返回渲染后的完整 HTML 与最终落地 URL
    @MainActor
    func fetchRenderedHtml(
        urlString: String,
        headers: [String: String] = [:],
        waitSeconds: Double = 2.0,
        timeoutSeconds: Double = 14.0
    ) async throws -> WebFetchResult {
        let normalized = BookSourceEngine.normalizeUrl(urlString)
        guard let url = URL(string: normalized) else {
            throw NSError(domain: "HeadlessWebFetcher", code: -1, userInfo: [NSLocalizedDescriptionKey: "无效网址"])
        }
        return try await withCheckedThrowingContinuation { continuation in
            let runner = HtmlFetchRunner(
                url: url,
                headers: headers,
                waitSeconds: waitSeconds,
                timeoutSeconds: timeoutSeconds,
                completion: { result in
                    continuation.resume(with: result)
                }
            )
            runner.start()
        }
    }

    /// 嗅探影视网页中的真实 `.m3u8` / `.mp4` 播放直链（拦截网络请求 + DOM `<video>` 提取双路并行）
    @MainActor
    func sniffVideoStream(
        pageUrl: String,
        headers: [String: String] = [:],
        timeoutSeconds: Double = 12.0
    ) async -> SniffedMediaResult? {
        let normalized = BookSourceEngine.normalizeUrl(pageUrl)
        guard let url = URL(string: normalized) else { return nil }
        return await withCheckedContinuation { continuation in
            let runner = MediaSniffRunner(
                url: url,
                headers: headers,
                timeoutSeconds: timeoutSeconds,
                completion: { res in
                    continuation.resume(returning: res)
                }
            )
            runner.start()
        }
    }
}

// MARK: - HTML 渲染抓取执行器

@MainActor
private final class HtmlFetchRunner: NSObject, WKNavigationDelegate {
    private let url: URL
    private let headers: [String: String]
    private let waitSeconds: Double
    private let timeoutSeconds: Double
    private var completion: ((Result<HeadlessWebFetcher.WebFetchResult, Error>) -> Void)?
    private var webView: WKWebView?
    private var selfRetain: HtmlFetchRunner?
    private var timeoutTask: Task<Void, Never>?
    private var finished = false

    init(
        url: URL,
        headers: [String: String],
        waitSeconds: Double,
        timeoutSeconds: Double,
        completion: @escaping (Result<HeadlessWebFetcher.WebFetchResult, Error>) -> Void
    ) {
        self.url = url
        self.headers = headers
        self.waitSeconds = waitSeconds
        self.timeoutSeconds = timeoutSeconds
        self.completion = completion
    }

    func start() {
        selfRetain = self
        let cfg = WKWebViewConfiguration()
        cfg.websiteDataStore = .default()
        cfg.mediaTypesRequiringUserActionForPlayback = .all
        let wv = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 844), configuration: cfg)
        wv.customUserAgent = headers["User-Agent"] ?? BookSourceEngine.defaultUserAgent
        wv.navigationDelegate = self
        self.webView = wv

        var req = URLRequest(url: url)
        req.timeoutInterval = timeoutSeconds
        for (k, v) in headers {
            if let safe = BookSourceEngine.sanitizeHeaderValue(v) {
                req.setValue(safe, forHTTPHeaderField: k)
            }
        }
        wv.load(req)

        timeoutTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(timeoutSeconds * 1_000_000_000))
            await MainActor.run {
                self?.extractAndFinish(isTimeout: true)
            }
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        guard !finished else { return }
        Task { [weak self] in
            guard let self else { return }
            try? await Task.sleep(nanoseconds: UInt64(self.waitSeconds * 1_000_000_000))
            await MainActor.run {
                self.extractAndFinish(isTimeout: false)
            }
        }
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        finish(.failure(error))
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        finish(.failure(error))
    }

    func webView(
        _ webView: WKWebView,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        if challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
           let trust = challenge.protectionSpace.serverTrust {
            completionHandler(.useCredential, URLCredential(trust: trust))
        } else {
            completionHandler(.performDefaultHandling, nil)
        }
    }

    private func extractAndFinish(isTimeout: Bool) {
        guard !finished, let wv = webView else { return }
        let finalUrl = wv.url?.absoluteString ?? url.absoluteString
        WKWebsiteDataStore.default().httpCookieStore.getAllCookies { cookies in
            for c in cookies { HTTPCookieStorage.shared.setCookie(c) }
        }
        wv.evaluateJavaScript("document.documentElement.outerHTML") { [weak self] val, err in
            Task { @MainActor in
                guard let self, !self.finished else { return }
                if let html = val as? String, !html.isEmpty {
                    self.finish(.success(HeadlessWebFetcher.WebFetchResult(html: html, finalUrl: finalUrl)))
                } else if isTimeout {
                    self.finish(.failure(NSError(domain: "HeadlessWebFetcher", code: -2, userInfo: [NSLocalizedDescriptionKey: "无头网页抓取超时"])))
                } else {
                    self.finish(.failure(err ?? NSError(domain: "HeadlessWebFetcher", code: -3, userInfo: [NSLocalizedDescriptionKey: "网页内容为空"])))
                }
            }
        }
    }

    private func finish(_ result: Result<HeadlessWebFetcher.WebFetchResult, Error>) {
        guard !finished else { return }
        finished = true
        timeoutTask?.cancel()
        webView?.stopLoading()
        webView?.navigationDelegate = nil
        webView = nil
        let cb = completion
        completion = nil
        cb?(result)
        selfRetain = nil
    }
}

// MARK: - 影视流媒体嗅探执行器

@MainActor
private final class MediaSniffRunner: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
    private let url: URL
    private let headers: [String: String]
    private let timeoutSeconds: Double
    private var completion: ((HeadlessWebFetcher.SniffedMediaResult?) -> Void)?
    private var webView: WKWebView?
    private var selfRetain: MediaSniffRunner?
    private var timeoutTask: Task<Void, Never>?
    private var finished = false

    private static let hookJS = """
    (function() {
      function report(u) {
        if (!u || typeof u !== 'string') return;
        var low = u.toLowerCase();
        if (low.indexOf('.m3u8') >= 0 || low.indexOf('.mp4') >= 0 || low.indexOf('.flv') >= 0 || low.indexOf('m3u8?') >= 0 || low.indexOf('mp4?') >= 0) {
          try { window.webkit.messageHandlers.mediaSniffer.postMessage(u); } catch(e) {}
        }
      }
      var origOpen = XMLHttpRequest.prototype.open;
      XMLHttpRequest.prototype.open = function(m, u) { report(u); return origOpen.apply(this, arguments); };
      if (window.fetch) {
        var origFetch = window.fetch;
        window.fetch = function(input) {
          var u = (typeof input === 'string') ? input : (input && input.url);
          report(u);
          return origFetch.apply(this, arguments);
        };
      }
      setInterval(function() {
        var vids = document.querySelectorAll('video, source, iframe');
        for (var i = 0; i < vids.length; i++) {
          var el = vids[i];
          report(el.currentSrc || el.src || el.getAttribute('src'));
        }
      }, 600);
    })();
    """

    init(
        url: URL,
        headers: [String: String],
        timeoutSeconds: Double,
        completion: @escaping (HeadlessWebFetcher.SniffedMediaResult?) -> Void
    ) {
        self.url = url
        self.headers = headers
        self.timeoutSeconds = timeoutSeconds
        self.completion = completion
    }

    func start() {
        selfRetain = self
        let uc = WKUserContentController()
        uc.add(self, name: "mediaSniffer")
        uc.addUserScript(WKUserScript(source: Self.hookJS, injectionTime: .atDocumentStart, forMainFrameOnly: false))

        let cfg = WKWebViewConfiguration()
        cfg.userContentController = uc
        cfg.websiteDataStore = .default()
        cfg.allowsInlineMediaPlayback = true
        cfg.mediaTypesRequiringUserActionForPlayback = []

        let wv = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 844), configuration: cfg)
        wv.customUserAgent = headers["User-Agent"] ?? BookSourceEngine.defaultUserAgent
        wv.navigationDelegate = self
        self.webView = wv

        var req = URLRequest(url: url)
        for (k, v) in headers {
            if let safe = BookSourceEngine.sanitizeHeaderValue(v) {
                req.setValue(safe, forHTTPHeaderField: k)
            }
        }
        wv.load(req)

        timeoutTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(timeoutSeconds * 1_000_000_000))
            await MainActor.run {
                self?.finish(nil)
            }
        }
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard !finished, let raw = message.body as? String else { return }
        let resolved = BookSourceEngine.resolveUrl(base: webView?.url?.absoluteString ?? url.absoluteString, relative: raw)
        if Self.looksLikePlayableStream(resolved) {
            var outHeaders = headers
            if outHeaders["Referer"] == nil, let ref = BookSourceEngine.sanitizeHeaderValue(webView?.url?.absoluteString ?? url.absoluteString) {
                outHeaders["Referer"] = ref
            }
            if outHeaders["User-Agent"] == nil {
                outHeaders["User-Agent"] = BookSourceEngine.defaultUserAgent
            }
            finish(HeadlessWebFetcher.SniffedMediaResult(streamUrl: resolved, headers: outHeaders))
        }
    }

    func webView(
        _ webView: WKWebView,
        decidePolicyFor navigationAction: WKNavigationAction,
        decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
    ) {
        if let candidate = navigationAction.request.url?.absoluteString, Self.looksLikePlayableStream(candidate) {
            var outHeaders = headers
            outHeaders["Referer"] = BookSourceEngine.sanitizeHeaderValue(webView.url?.absoluteString ?? url.absoluteString) ?? ""
            outHeaders["User-Agent"] = BookSourceEngine.defaultUserAgent
            decisionHandler(.cancel)
            finish(HeadlessWebFetcher.SniffedMediaResult(streamUrl: candidate, headers: outHeaders))
            return
        }
        decisionHandler(.allow)
    }

    func webView(
        _ webView: WKWebView,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        if challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
           let trust = challenge.protectionSpace.serverTrust {
            completionHandler(.useCredential, URLCredential(trust: trust))
        } else {
            completionHandler(.performDefaultHandling, nil)
        }
    }

    private static func looksLikePlayableStream(_ s: String) -> Bool {
        let low = s.lowercased()
        guard low.hasPrefix("http://") || low.hasPrefix("https://") else { return false }
        let banned = [".js", ".css", ".png", ".jpg", ".jpeg", ".gif", ".svg", ".ico", ".woff", "doubleclick", "googlesyndication"]
        if banned.contains(where: { low.contains($0) }) { return false }
        return low.contains(".m3u8") || low.contains(".mp4") || low.contains(".flv") || low.contains("m3u8?") || low.contains("mp4?")
    }

    private func finish(_ result: HeadlessWebFetcher.SniffedMediaResult?) {
        guard !finished else { return }
        finished = true
        timeoutTask?.cancel()
        webView?.configuration.userContentController.removeScriptMessageHandler(forName: "mediaSniffer")
        webView?.stopLoading()
        webView?.navigationDelegate = nil
        webView = nil
        let cb = completion
        completion = nil
        cb?(result)
        selfRetain = nil
    }
}
