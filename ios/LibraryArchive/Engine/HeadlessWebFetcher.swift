import Foundation
import UIKit
import WebKit

/// 后台无头 WKWebView 引擎（v2.1 满血升级版）：
/// 1. 临时挂载 1x1 透明 WebView 到前台 Window，防止 iOS 挂起 WAF JS 探针（如起点 `/probe.js`、Cloudflare 挑战）与视频播放器；
/// 2. 严格等待 `WKWebsiteDataStore.httpCookieStore` 全量同步回 `HTTPCookieStorage.shared` 后才返回，彻底杜绝 Cookie 竞态丢失；
/// 3. 自动识别 WAF 空壳页重载等待（probe.js 执行写 Cookie 并 reload 后抓取真实页面）；
/// 4. 支持自定义 `webJs` 注入执行（供 Legado `java.webView` / `ruleContent.webJs` 使用）；
/// 5. 影视播放页多路流媒体嗅探（拦截 XHR/Fetch/Video/Iframe/Navigation 中的 `.m3u8` / `.mp4` / `.flv` / `.mpd`）。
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
        customJs: String? = nil,
        desktopMode: Bool = true,
        waitSeconds: Double = 1.8,
        timeoutSeconds: Double = 15.0
    ) async throws -> WebFetchResult {
        let normalized = BookSourceEngine.normalizeUrl(urlString)
        guard let url = URL(string: normalized) else {
            throw NSError(domain: "HeadlessWebFetcher", code: -1, userInfo: [NSLocalizedDescriptionKey: "无效网址"])
        }
        return try await withCheckedThrowingContinuation { continuation in
            let runner = HtmlFetchRunner(
                url: url,
                headers: headers,
                customJs: customJs,
                desktopMode: desktopMode,
                waitSeconds: waitSeconds,
                timeoutSeconds: timeoutSeconds,
                completion: { result in
                    continuation.resume(with: result)
                }
            )
            runner.start()
        }
    }

    /// 嗅探影视网页中的真实 `.m3u8` / `.mp4` / `.flv` / `.mpd` 播放直链
    @MainActor
    func sniffVideoStream(
        pageUrl: String,
        headers: [String: String] = [:],
        timeoutSeconds: Double = 14.0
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

    @MainActor
    static func activeKeyWindow() -> UIWindow? {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows)
            .first(where: { $0.isKeyWindow })
            ?? UIApplication.shared.connectedScenes
                .compactMap { $0 as? UIWindowScene }
                .flatMap(\.windows)
                .first
    }

    @MainActor
    static func syncCookiesToSharedStorage() async {
        let cookies: [HTTPCookie] = await withCheckedContinuation { cont in
            WKWebsiteDataStore.default().httpCookieStore.getAllCookies { list in
                cont.resume(returning: list)
            }
        }
        for c in cookies {
            HTTPCookieStorage.shared.setCookie(c)
        }
    }
}

// MARK: - HTML 渲染抓取执行器（支持 WAF 自动重载等待 + 严格 Cookie 同步）

@MainActor
private final class HtmlFetchRunner: NSObject, WKNavigationDelegate {
    private let url: URL
    private let headers: [String: String]
    private let customJs: String?
    private let desktopMode: Bool
    private let waitSeconds: Double
    private let timeoutSeconds: Double
    private var completion: ((Result<HeadlessWebFetcher.WebFetchResult, Error>) -> Void)?
    private var webView: WKWebView?
    private var selfRetain: HtmlFetchRunner?
    private var timeoutTask: Task<Void, Never>?
    private var delayTask: Task<Void, Never>?
    private var finished = false
    private var wafWaitAttempts = 0

    init(
        url: URL,
        headers: [String: String],
        customJs: String?,
        desktopMode: Bool,
        waitSeconds: Double,
        timeoutSeconds: Double,
        completion: @escaping (Result<HeadlessWebFetcher.WebFetchResult, Error>) -> Void
    ) {
        self.url = url
        self.headers = headers
        self.customJs = customJs
        self.desktopMode = desktopMode
        self.waitSeconds = waitSeconds
        self.timeoutSeconds = timeoutSeconds
        self.completion = completion
    }

    func start() {
        selfRetain = self
        let cfg = WKWebViewConfiguration()
        cfg.websiteDataStore = .default()
        cfg.mediaTypesRequiringUserActionForPlayback = .all
        if desktopMode {
            cfg.defaultWebpagePreferences.preferredContentMode = .desktop
        }
        let wv = WKWebView(frame: CGRect(x: 0, y: 0, width: 1024, height: 768), configuration: cfg)
        wv.alpha = 0.01
        wv.isUserInteractionEnabled = false
        wv.customUserAgent = headers["User-Agent"] ?? BookSourceEngine.defaultUserAgent
        wv.navigationDelegate = self
        if let win = HeadlessWebFetcher.activeKeyWindow() {
            win.addSubview(wv)
        }
        self.webView = wv

        var req = URLRequest(url: url)
        req.timeoutInterval = timeoutSeconds
        for (k, v) in headers {
            if let safe = BookSourceEngine.sanitizeHeaderValue(v) {
                req.setValue(safe, forHTTPHeaderField: k)
            }
        }
        // 将已有 HTTPCookieStorage Cookie 同步给 WKWebView 再加载
        let sharedCookies = HTTPCookieStorage.shared.cookies(for: url) ?? []
        if sharedCookies.isEmpty {
            wv.load(req)
        } else {
            let group = DispatchGroup()
            for c in sharedCookies {
                group.enter()
                cfg.websiteDataStore.httpCookieStore.setCookie(c) { group.leave() }
            }
            group.notify(queue: .main) { [weak self] in
                guard let self, !self.finished else { return }
                self.webView?.load(req)
            }
        }

        timeoutTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(timeoutSeconds * 1_000_000_000))
            await MainActor.run {
                self?.extractAndFinish(isTimeout: true)
            }
        }
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        // WAF 探针触发跳转或刷新时取消上一轮延迟提取，等待新页面加载完成
        delayTask?.cancel()
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        guard !finished else { return }
        delayTask?.cancel()
        delayTask = Task { [weak self] in
            guard let self else { return }
            try? await Task.sleep(nanoseconds: UInt64(self.waitSeconds * 1_000_000_000))
            guard !Task.isCancelled else { return }
            await MainActor.run {
                self.checkWafAndExtract()
            }
        }
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        let nsErr = error as NSError
        if nsErr.domain == NSURLErrorDomain && nsErr.code == NSURLErrorCancelled { return }
        finish(.failure(error))
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        let nsErr = error as NSError
        if nsErr.domain == NSURLErrorDomain && nsErr.code == NSURLErrorCancelled { return }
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

    private func checkWafAndExtract() {
        guard !finished, let wv = webView else { return }
        wv.evaluateJavaScript("document.documentElement ? document.documentElement.outerHTML : ''") { [weak self] val, _ in
            Task { @MainActor in
                guard let self, !self.finished else { return }
                let html = (val as? String) ?? ""
                // 检测是否为起点/Cloudflare/WAF 探针过渡页（还没自动 reload 完成）
                if self.wafWaitAttempts < 2 && Self.looksLikeTransitionalWafShell(html) {
                    self.wafWaitAttempts += 1
                    self.delayTask = Task { [weak self] in
                        try? await Task.sleep(nanoseconds: 2_200_000_000)
                        guard !Task.isCancelled else { return }
                        await MainActor.run {
                            self?.checkWafAndExtract()
                        }
                    }
                    return
                }
                self.extractAndFinish(isTimeout: false)
            }
        }
    }

    private static func looksLikeTransitionalWafShell(_ html: String) -> Bool {
        let low = html.lowercased()
        if html.count < 1600 && (low.contains("probe.js") || low.contains("var buid") || low.contains("x-waf-captcha")) {
            return true
        }
        if low.contains("just a moment...") || low.contains("checking your browser") || low.contains("cf-browser-verification") {
            return true
        }
        return false
    }

    private func extractAndFinish(isTimeout: Bool) {
        guard !finished, let wv = webView else { return }
        let finalUrl = wv.url?.absoluteString ?? url.absoluteString
        let scriptToRun: String
        if let custom = customJs?.trimmingCharacters(in: .whitespacesAndNewlines), !custom.isEmpty {
            scriptToRun = "(function(){ try { var r = (function(){ \(custom) })(); return (r === undefined || r === null) ? document.documentElement.outerHTML : String(r); } catch(e) { return document.documentElement.outerHTML; } })()"
        } else {
            scriptToRun = "document.documentElement ? document.documentElement.outerHTML : ''"
        }

        Task { @MainActor [weak self] in
            guard let self, !self.finished else { return }
            // 先严格等待 Cookie 落盘同步到 HTTPCookieStorage.shared，杜绝竞态丢失！
            await HeadlessWebFetcher.syncCookiesToSharedStorage()
            guard !self.finished, let wvNow = self.webView else { return }
            wvNow.evaluateJavaScript(scriptToRun) { [weak self] val, err in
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
    }

    private func finish(_ result: Result<HeadlessWebFetcher.WebFetchResult, Error>) {
        guard !finished else { return }
        finished = true
        timeoutTask?.cancel()
        delayTask?.cancel()
        webView?.stopLoading()
        webView?.navigationDelegate = nil
        webView?.removeFromSuperview()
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
        if (low.indexOf('.m3u8') >= 0 || low.indexOf('.mp4') >= 0 || low.indexOf('.flv') >= 0 || low.indexOf('.mpd') >= 0 || low.indexOf('m3u8?') >= 0 || low.indexOf('mp4?') >= 0 || low.indexOf('/hls/') >= 0 || low.indexOf('mime=video') >= 0) {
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
        try {
          var html = document.documentElement ? document.documentElement.innerHTML : '';
          var m = html.match(/https?:\\/\\/[^"'\\s<>]+?\\.(?:m3u8|mp4|flv)(?:\\?[^"'\\s<>]*)?/i);
          if (m && m[0]) report(m[0]);
        } catch(e) {}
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
        wv.alpha = 0.01
        wv.isUserInteractionEnabled = false
        wv.customUserAgent = headers["User-Agent"] ?? BookSourceEngine.defaultUserAgent
        wv.navigationDelegate = self
        if let win = HeadlessWebFetcher.activeKeyWindow() {
            win.addSubview(wv)
        }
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
        let banned = [".js", ".css", ".png", ".jpg", ".jpeg", ".gif", ".svg", ".ico", ".woff", "doubleclick", "googlesyndication", "beacon", "analytics"]
        if banned.contains(where: { low.contains($0) }) { return false }
        return low.contains(".m3u8") || low.contains(".mp4") || low.contains(".flv") || low.contains(".mpd") || low.contains("m3u8?") || low.contains("mp4?") || low.contains("/hls/") || low.contains("mime=video")
    }

    private func finish(_ result: HeadlessWebFetcher.SniffedMediaResult?) {
        guard !finished else { return }
        finished = true
        timeoutTask?.cancel()
        webView?.configuration.userContentController.removeScriptMessageHandler(forName: "mediaSniffer")
        webView?.stopLoading()
        webView?.navigationDelegate = nil
        webView?.removeFromSuperview()
        webView = nil
        let cb = completion
        completion = nil
        cb?(result)
        selfRetain = nil
    }
}
