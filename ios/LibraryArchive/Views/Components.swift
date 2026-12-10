import SwiftUI
import UIKit
import WebKit

// MARK: - 带防盗链 Referer / 磁盘缓存 / 宽松 TLS 的图像加载器

final class ArchiveImageLoader: ObservableObject {
    @Published var image: UIImage?
    @Published var isFailed: Bool = false

    private static let cache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.countLimit = 260
        c.totalCostLimit = 90 * 1024 * 1024
        return c
    }()

    private static let diskCacheDir: URL = {
        let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let dir = base.appendingPathComponent("ArchiveImageCache", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }()

    private static let tlsDelegate = LenientTLSDelegate()
    private static let session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 12
        cfg.timeoutIntervalForResource = 25
        cfg.httpCookieStorage = HTTPCookieStorage.shared
        return URLSession(configuration: cfg, delegate: tlsDelegate, delegateQueue: nil)
    }()

    private var task: Task<Void, Never>?
    private var currentKey: String = ""

    private static func diskPath(for key: String) -> URL {
        var h: UInt64 = 5381
        for b in key.utf8 { h = ((h << 5) &+ h) &+ UInt64(b) }
        return diskCacheDir.appendingPathComponent("img_\(String(h, radix: 16)).dat")
    }

    static func cachedImage(for urlString: String?) -> UIImage? {
        guard let raw = urlString?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else { return nil }
        let normalized = BookSourceEngine.normalizeUrl(raw)
        return cache.object(forKey: NSString(string: normalized))
    }

    static func fetchImage(urlString: String?, referer: String?, extraHeaders: [String: String] = [:]) async -> UIImage? {
        guard let raw = urlString?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else { return nil }
        let normalized = BookSourceEngine.normalizeUrl(raw)
        let key = NSString(string: normalized)
        if let cached = cache.object(forKey: key) { return cached }
        let dPath = diskPath(for: normalized)
        if let diskData = try? Data(contentsOf: dPath), let diskImg = UIImage(data: diskData) {
            cache.setObject(diskImg, forKey: key, cost: diskData.count)
            return diskImg
        }
        guard let url = URL(string: normalized) else { return nil }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        if let safeRef = BookSourceEngine.sanitizeHeaderValue(referer) {
            req.setValue(safeRef, forHTTPHeaderField: "Referer")
        }
        for (hk, hv) in extraHeaders {
            if let safe = BookSourceEngine.sanitizeHeaderValue(hv) {
                req.setValue(safe, forHTTPHeaderField: hk)
            }
        }
        if let (data, _) = try? await session.data(for: req),
           let uiImg = UIImage(data: data) {
            cache.setObject(uiImg, forKey: key, cost: data.count)
            try? data.write(to: dPath, options: .atomic)
            return uiImg
        }
        return nil
    }

    static func resolveLocalImagePath(_ raw: String) -> String {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if t.hasPrefix("/") { return t }
        if t.hasPrefix("file://"), let u = URL(string: t) { return u.path }
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return base.appendingPathComponent("ArchiveStore", isDirectory: true).appendingPathComponent(t).path
    }

    func load(urlString: String?, referer: String?, localFilePath: String? = nil, extraHeaders: [String: String] = [:]) {
        if let lp = localFilePath, !lp.isEmpty {
            let resolvedLp = Self.resolveLocalImagePath(lp)
            let localKey = "local:\(resolvedLp)"
            if currentKey == localKey && image != nil { return }
            currentKey = localKey
            isFailed = false
            task?.cancel()
            if let cached = Self.cache.object(forKey: NSString(string: localKey)) {
                self.image = cached
                return
            }
            self.image = nil
            task = Task.detached(priority: .userInitiated) {
                if let img = UIImage(contentsOfFile: resolvedLp) {
                    Self.cache.setObject(img, forKey: NSString(string: localKey))
                    await MainActor.run {
                        if self.currentKey == localKey { self.image = img }
                    }
                } else {
                    await MainActor.run {
                        if self.currentKey == localKey { self.isFailed = true }
                    }
                }
            }
            return
        }

        guard let raw = urlString?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else {
            currentKey = ""
            self.image = nil
            self.isFailed = false
            return
        }
        let normalized = BookSourceEngine.normalizeUrl(raw)
        if currentKey == normalized && image != nil { return }
        currentKey = normalized
        isFailed = false

        let key = NSString(string: normalized)
        if let cached = Self.cache.object(forKey: key) {
            self.image = cached
            return
        }
        // 切换目标 URL 时立即清掉旧图，消除列表复用闪烁
        self.image = nil
        task?.cancel()
        task = Task {
            let loaded = await Self.fetchImage(urlString: normalized, referer: referer, extraHeaders: extraHeaders)
            guard !Task.isCancelled else { return }
            await MainActor.run {
                guard self.currentKey == normalized else { return }
                if let loaded {
                    self.image = loaded
                    self.isFailed = false
                } else {
                    self.isFailed = true
                }
            }
        }
    }

    func cancel() {
        task?.cancel()
    }
}

/// 档案风书籍/影视封面组件（支持网络图 + 本地文件封面）
struct ArchiveCoverView: View {
    let urlString: String?
    let referer: String?
    let title: String
    let code: String
    let badge: String
    let palette: ArchivePalette
    var aspectRatio: CGFloat = 0.72
    var cornerRadius: CGFloat = 10
    var localFilePath: String? = nil

    @StateObject private var loader = ArchiveImageLoader()

    var body: some View {
        ZStack {
            if let img = loader.image {
                Image(uiImage: img)
                    .resizable()
                    .scaledToFill()
            } else {
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text(badge)
                            .font(.system(size: 9, weight: .semibold, design: .monospaced))
                            .foregroundColor(palette.inkMuted)
                        Spacer()
                    }
                    Spacer()
                    Text(title)
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(palette.inkPrimary)
                        .lineLimit(3)
                        .multilineTextAlignment(.leading)
                    Text(code)
                        .font(.system(size: 9, design: .monospaced))
                        .foregroundColor(palette.inkMuted)
                }
                .padding(8)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(palette.surfaceSubtle)
            }
        }
        .aspectRatio(aspectRatio, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .stroke(palette.hairline, lineWidth: 0.8)
        )
        .onAppear { loader.load(urlString: urlString, referer: referer, localFilePath: localFilePath) }
        .onChange(of: urlString) { newVal in loader.load(urlString: newVal, referer: referer, localFilePath: localFilePath) }
        .onChange(of: localFilePath) { newVal in loader.load(urlString: urlString, referer: referer, localFilePath: newVal) }
        .onDisappear { loader.cancel() }
    }
}

/// 原生漫画整页渲染组件（严格保持原图真实宽高比，绝不裁切条漫与宽幅跨页！）
struct ArchiveComicPageImage: View {
    let page: ComicPageItem
    let fallbackReferer: String?
    let fitScreen: Bool

    @StateObject private var loader = ArchiveImageLoader()

    var body: some View {
        Group {
            if let img = loader.image {
                if fitScreen {
                    Image(uiImage: img)
                        .resizable()
                        .scaledToFit()
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    Image(uiImage: img)
                        .resizable()
                        .aspectRatio(img.size.width / max(1, img.size.height), contentMode: .fit)
                        .frame(maxWidth: .infinity)
                }
            } else if loader.isFailed {
                VStack(spacing: 8) {
                    Image(systemName: "photo.badge.exclamationmark")
                        .font(.system(size: 24))
                        .foregroundColor(.white.opacity(0.5))
                    Text("第 \(page.index + 1) 页加载失败")
                        .font(.system(size: 12))
                        .foregroundColor(.white.opacity(0.6))
                    Button("点击重试") {
                        loader.load(
                            urlString: page.url,
                            referer: page.referer ?? fallbackReferer,
                            localFilePath: page.localPath,
                            extraHeaders: page.headers
                        )
                    }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(.white)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 5)
                    .background(Color.white.opacity(0.18))
                    .clipShape(Capsule())
                }
                .frame(maxWidth: .infinity)
                .frame(height: 260)
                .background(Color.white.opacity(0.05))
            } else {
                VStack(spacing: 8) {
                    ProgressView().tint(.white.opacity(0.7))
                    Text("第 \(page.index + 1) 页")
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundColor(.white.opacity(0.5))
                }
                .frame(maxWidth: .infinity)
                .frame(height: fitScreen ? 360 : 420)
                .background(Color.white.opacity(0.04))
            }
        }
        .onAppear {
            loader.load(
                urlString: page.url,
                referer: page.referer ?? fallbackReferer,
                localFilePath: page.localPath,
                extraHeaders: page.headers
            )
        }
        .onChange(of: page.id) { _ in
            loader.load(
                urlString: page.url,
                referer: page.referer ?? fallbackReferer,
                localFilePath: page.localPath,
                extraHeaders: page.headers
            )
        }
        .onDisappear { loader.cancel() }
    }
}

/// 轻量胶囊筛选按钮
struct ArchiveChip: View {
    let title: String
    let selected: Bool
    let palette: ArchivePalette
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 12.5, weight: selected ? .semibold : .medium))
                .foregroundColor(selected ? palette.primaryButtonFg : palette.inkSecondary)
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .background(selected ? palette.primaryButtonBg : palette.surface)
                .clipShape(Capsule())
                .overlay(
                    Capsule()
                        .stroke(selected ? Color.clear : palette.hairline, lineWidth: 0.8)
                )
        }
        .buttonStyle(.plain)
    }
}

/// 档案风空状态/引导卡片
struct ArchiveEmptyCard: View {
    let icon: String
    let title: String
    let subtitle: String
    let actionTitle: String?
    let palette: ArchivePalette
    var secondaryActionTitle: String? = nil
    var action: (() -> Void)? = nil
    var secondaryAction: (() -> Void)? = nil

    var body: some View {
        VStack(spacing: 12) {
            Image(systemName: icon)
                .font(.system(size: 28, weight: .light))
                .foregroundColor(palette.inkMuted)
                .padding(.top, 6)
            Text(title)
                .font(.system(size: 15, weight: .semibold))
                .foregroundColor(palette.inkPrimary)
            Text(subtitle)
                .font(.system(size: 13))
                .foregroundColor(palette.inkSecondary)
                .multilineTextAlignment(.center)
                .lineSpacing(3)
            HStack(spacing: 10) {
                if let btnTitle = actionTitle, let act = action {
                    Button(action: act) {
                        Text(btnTitle)
                            .font(.system(size: 13.5, weight: .semibold))
                            .foregroundColor(palette.primaryButtonFg)
                            .padding(.horizontal, 18)
                            .padding(.vertical, 9)
                            .background(palette.primaryButtonBg)
                            .clipShape(Capsule())
                    }
                }
                if let secTitle = secondaryActionTitle, let secAct = secondaryAction {
                    Button(action: secAct) {
                        Text(secTitle)
                            .font(.system(size: 13.5, weight: .semibold))
                            .foregroundColor(palette.inkPrimary)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 9)
                            .background(palette.surfaceSubtle)
                            .clipShape(Capsule())
                            .overlay(Capsule().stroke(palette.hairline, lineWidth: 0.8))
                    }
                }
            }
            .padding(.top, 4)
        }
        .padding(22)
        .frame(maxWidth: .infinity)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(palette.hairline, lineWidth: 0.8)
        )
    }
}

// MARK: - 内置 WKWebView 网页登录/过验证窗（默认桌面模式防跳下载页 + 双向 Cookie 同步 + 网盘 Token 自动提取）

struct WebAuthSheetView: View {
    let context: WebAuthContext
    let palette: ArchivePalette
    let onCompleteAndRetry: () -> Void
    var onDismissed: (() -> Void)? = nil
    @Environment(\.dismiss) private var dismiss

    @State private var currentUrl: String = ""
    @State private var canGoBack: Bool = false
    @State private var canGoForward: Bool = false
    @State private var isLoading: Bool = true
    @State private var webViewRef: WKWebView? = nil
    @State private var statusBanner: String? = nil
    @State private var didHandleClose: Bool = false

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if let hint = statusBanner ?? context.hint, !hint.isEmpty {
                    HStack(spacing: 8) {
                        Image(systemName: "info.circle.fill")
                            .font(.system(size: 12.5))
                            .foregroundColor(palette.inkSecondary)
                        Text(hint)
                            .font(.system(size: 12))
                            .foregroundColor(palette.inkSecondary)
                            .lineLimit(2)
                        Spacer()
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(palette.surfaceSubtle)
                }

                if !currentUrl.isEmpty {
                    HStack(spacing: 6) {
                        Image(systemName: context.desktopMode ? "desktopcomputer" : "globe")
                            .font(.system(size: 10.5))
                            .foregroundColor(palette.inkMuted)
                        Text(currentUrl)
                            .font(.system(size: 11, design: .monospaced))
                            .foregroundColor(palette.inkMuted)
                            .lineLimit(1)
                            .truncationMode(.middle)
                        Spacer()
                        Button("清Cookie") {
                            clearCurrentSiteCookies()
                        }
                        .font(.system(size: 11, weight: .medium))
                        .foregroundColor(palette.statusError)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 5)
                    .background(palette.surface)
                    Divider()
                }

                if isLoading {
                    ProgressView()
                        .progressViewStyle(.linear)
                        .tint(palette.inkPrimary)
                }

                ArchiveWKWebView(
                    initialUrl: context.url,
                    desktopMode: context.desktopMode,
                    customUserAgent: context.customUserAgent,
                    currentUrl: $currentUrl,
                    canGoBack: $canGoBack,
                    canGoForward: $canGoForward,
                    isLoading: $isLoading,
                    webViewRef: $webViewRef
                )
            }
            .navigationTitle(context.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItemGroup(placement: .topBarLeading) {
                    Button {
                        if canGoBack {
                            webViewRef?.goBack()
                        } else {
                            syncCookiesAndClose(triggerRetry: false)
                        }
                    } label: {
                        Image(systemName: canGoBack ? "chevron.backward" : "xmark")
                    }
                    if canGoBack {
                        Button("关闭") { syncCookiesAndClose(triggerRetry: false) }
                            .font(.system(size: 13.5))
                    }
                    if canGoForward {
                        Button { webViewRef?.goForward() } label: {
                            Image(systemName: "chevron.forward")
                        }
                    }
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button {
                        webViewRef?.reload()
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    Button {
                        syncCookiesAndClose(triggerRetry: true)
                    } label: {
                        Text("完成并重试")
                            .font(.system(size: 13.5, weight: .semibold))
                            .foregroundColor(palette.primaryButtonFg)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(palette.primaryButtonBg)
                            .clipShape(Capsule())
                    }
                }
            }
            .onDisappear {
                // 防止手势下滑关闭 sheet 时漏同步 Cookie
                if !didHandleClose {
                    didHandleClose = true
                    Task { @MainActor in
                        if let wv = webViewRef,
                           (currentUrl.contains("alipan.com") || currentUrl.contains("aliyundrive.com")) {
                            await CloudDriveService.shared.captureAliyunTokenFromWebView(wv)
                        }
                        await CloudDriveService.shared.syncFromWebViewCookies()
                        onDismissed?()
                    }
                }
            }
        }
    }

    private func clearCurrentSiteCookies() {
        let host = URL(string: currentUrl.isEmpty ? context.url : currentUrl)?.host ?? ""
        Task { @MainActor in
            let cookieStore = WKWebsiteDataStore.default().httpCookieStore
            let all: [HTTPCookie] = await withCheckedContinuation { cont in
                cookieStore.getAllCookies { cont.resume(returning: $0) }
            }
            for c in all where host.isEmpty || host.localizedCaseInsensitiveContains(c.domain.trimmingCharacters(in: CharacterSet(charactersIn: "."))) || c.domain.localizedCaseInsensitiveContains(host) {
                await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
                    cookieStore.delete(c) { cont.resume() }
                }
                HTTPCookieStorage.shared.deleteCookie(c)
            }
            statusBanner = "已清除当前站点 Cookie，正在重新加载..."
            webViewRef?.reload()
        }
    }

    private func syncCookiesAndClose(triggerRetry: Bool) {
        didHandleClose = true
        Task { @MainActor in
            if let wv = webViewRef,
               (currentUrl.contains("alipan.com") || currentUrl.contains("aliyundrive.com")) {
                await CloudDriveService.shared.captureAliyunTokenFromWebView(wv)
            }
            await CloudDriveService.shared.syncFromWebViewCookies()
            dismiss()
            onDismissed?()
            if triggerRetry {
                onCompleteAndRetry()
            }
        }
    }
}

private struct ArchiveWKWebView: UIViewRepresentable {
    let initialUrl: String
    let desktopMode: Bool
    let customUserAgent: String?
    @Binding var currentUrl: String
    @Binding var canGoBack: Bool
    @Binding var canGoForward: Bool
    @Binding var isLoading: Bool
    @Binding var webViewRef: WKWebView?

    func makeCoordinator() -> Coordinator {
        Coordinator(parent: self)
    }

    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        cfg.websiteDataStore = .default()
        cfg.allowsInlineMediaPlayback = true
        if desktopMode {
            cfg.defaultWebpagePreferences.preferredContentMode = .desktop
        }
        let wv = WKWebView(frame: .zero, configuration: cfg)
        let effectiveUA = customUserAgent?.trimmingCharacters(in: .whitespacesAndNewlines)
        if let ua = effectiveUA, !ua.isEmpty {
            wv.customUserAgent = ua
        } else if desktopMode {
            wv.customUserAgent = CloudDriveService.desktopUserAgent
        } else {
            wv.customUserAgent = BookSourceEngine.defaultUserAgent
        }
        wv.navigationDelegate = context.coordinator
        wv.uiDelegate = context.coordinator
        wv.allowsBackForwardNavigationGestures = true
        DispatchQueue.main.async { self.webViewRef = wv }

        // 先将 HTTPCookieStorage.shared 中已有 Cookie 反向同步进 WKWebsiteDataStore，再发起加载
        if let url = URL(string: BookSourceEngine.normalizeUrl(initialUrl)) {
            let sharedCookies = HTTPCookieStorage.shared.cookies(for: url) ?? []
            if sharedCookies.isEmpty {
                wv.load(URLRequest(url: url))
            } else {
                let group = DispatchGroup()
                for c in sharedCookies {
                    group.enter()
                    cfg.websiteDataStore.httpCookieStore.setCookie(c) { group.leave() }
                }
                group.notify(queue: .main) {
                    wv.load(URLRequest(url: url))
                }
            }
        }
        return wv
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate {
        let parent: ArchiveWKWebView
        init(parent: ArchiveWKWebView) { self.parent = parent }

        // 拦截网盘下载唤端 Scheme（彻底阻止夸克/UC/阿里网页跳 App Store 或「立即下载」）
        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction,
            decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
        ) {
            if let url = navigationAction.request.url {
                let scheme = (url.scheme ?? "").lowercased()
                if scheme != "http" && scheme != "https" && scheme != "about" && scheme != "blob" && scheme != "data" {
                    decisionHandler(.cancel)
                    return
                }
                let abs = url.absoluteString.lowercased()
                if abs.contains("apps.apple.com") || abs.contains("itunes.apple.com") || abs.contains("/download") && abs.contains("quark.cn") {
                    decisionHandler(.cancel)
                    return
                }
            }
            decisionHandler(.allow)
        }

        // 支持 target="_blank" OAuth/扫码登录弹窗在当前 WebView 内平滑打开
        func webView(
            _ webView: WKWebView,
            createWebViewWith configuration: WKWebViewConfiguration,
            for navigationAction: WKNavigationAction,
            windowFeatures: WKWindowFeatures
        ) -> WKWebView? {
            if let url = navigationAction.request.url {
                webView.load(URLRequest(url: url))
            }
            return nil
        }

        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            parent.isLoading = true
            parent.canGoBack = webView.canGoBack
            parent.canGoForward = webView.canGoForward
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            parent.isLoading = false
            parent.canGoBack = webView.canGoBack
            parent.canGoForward = webView.canGoForward
            let urlStr = webView.url?.absoluteString ?? ""
            parent.currentUrl = urlStr
            Task { @MainActor in
                if urlStr.contains("alipan.com") || urlStr.contains("aliyundrive.com") {
                    await CloudDriveService.shared.captureAliyunTokenFromWebView(webView)
                }
                await CloudDriveService.shared.syncFromWebViewCookies()
            }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            parent.isLoading = false
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            parent.isLoading = false
        }

        // 放行中小站点的自签或过期 TLS 证书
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
    }
}
