import SwiftUI
import UIKit
import WebKit

// MARK: - 带防盗链 Referer 与宽松 TLS 的封面图加载器

final class ArchiveImageLoader: ObservableObject {
    @Published var image: UIImage?
    private static let cache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.countLimit = 220
        return c
    }()
    private static let tlsDelegate = LenientTLSDelegate()
    private static let session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 10
        cfg.httpCookieStorage = HTTPCookieStorage.shared
        return URLSession(configuration: cfg, delegate: tlsDelegate, delegateQueue: nil)
    }()

    private var task: Task<Void, Never>?

    static func cachedImage(for urlString: String?) -> UIImage? {
        guard let raw = urlString?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else { return nil }
        let normalized = BookSourceEngine.normalizeUrl(raw)
        return cache.object(forKey: NSString(string: normalized))
    }

    static func fetchImage(urlString: String?, referer: String?) async -> UIImage? {
        guard let raw = urlString?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else { return nil }
        let normalized = BookSourceEngine.normalizeUrl(raw)
        let key = NSString(string: normalized)
        if let cached = cache.object(forKey: key) { return cached }
        guard let url = URL(string: normalized) else { return nil }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        if let safeRef = BookSourceEngine.sanitizeHeaderValue(referer) {
            req.setValue(safeRef, forHTTPHeaderField: "Referer")
        }
        if let (data, _) = try? await session.data(for: req),
           let uiImg = UIImage(data: data) {
            cache.setObject(uiImg, forKey: key)
            return uiImg
        }
        return nil
    }

    func load(urlString: String?, referer: String?) {
        guard let raw = urlString?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else {
            self.image = nil
            return
        }
        let normalized = BookSourceEngine.normalizeUrl(raw)
        let key = NSString(string: normalized)
        if let cached = Self.cache.object(forKey: key) {
            self.image = cached
            return
        }
        guard let url = URL(string: normalized) else { return }
        task?.cancel()
        task = Task {
            var req = URLRequest(url: url)
            req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
            if let safeRef = BookSourceEngine.sanitizeHeaderValue(referer) {
                req.setValue(safeRef, forHTTPHeaderField: "Referer")
            }
            if let (data, _) = try? await Self.session.data(for: req),
               let uiImg = UIImage(data: data),
               !Task.isCancelled {
                Self.cache.setObject(uiImg, forKey: key)
                await MainActor.run {
                    self.image = uiImg
                }
            }
        }
    }

    func cancel() {
        task?.cancel()
    }
}

/// 档案风书籍/影视封面组件
struct ArchiveCoverView: View {
    let urlString: String?
    let referer: String?
    let title: String
    let code: String
    let badge: String
    let palette: ArchivePalette
    var aspectRatio: CGFloat = 0.72
    var cornerRadius: CGFloat = 10

    @StateObject private var loader = ArchiveImageLoader()

    var body: some View {
        ZStack {
            if let img = loader.image {
                Image(uiImage: img)
                    .resizable()
                    .scaledToFill()
            } else {
                // 档案卡片精装无图占位（无廉价发光渐变）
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
        .onAppear { loader.load(urlString: urlString, referer: referer) }
        .onChange(of: urlString) { newVal in loader.load(urlString: newVal, referer: referer) }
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
    var action: (() -> Void)? = nil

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
                .padding(.top, 4)
            }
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

// MARK: - 内置 WKWebView 网页登录/过验证窗（自动将 Cookie 同步至 HTTPCookieStorage.shared）

struct WebAuthSheetView: View {
    let context: WebAuthContext
    let palette: ArchivePalette
    let onCompleteAndRetry: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var currentUrl: String = ""
    @State private var canGoBack: Bool = false
    @State private var isLoading: Bool = true
    @State private var webViewRef: WKWebView? = nil

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if isLoading {
                    ProgressView()
                        .progressViewStyle(.linear)
                        .tint(palette.inkPrimary)
                }
                ArchiveWKWebView(
                    initialUrl: context.url,
                    currentUrl: $currentUrl,
                    canGoBack: $canGoBack,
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
                            .font(.system(size: 14))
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
        }
    }

    private func syncCookiesAndClose(triggerRetry: Bool) {
        WKWebsiteDataStore.default().httpCookieStore.getAllCookies { cookies in
            for cookie in cookies {
                HTTPCookieStorage.shared.setCookie(cookie)
            }
            DispatchQueue.main.async {
                dismiss()
                if triggerRetry {
                    onCompleteAndRetry()
                }
            }
        }
    }
}

private struct ArchiveWKWebView: UIViewRepresentable {
    let initialUrl: String
    @Binding var currentUrl: String
    @Binding var canGoBack: Bool
    @Binding var isLoading: Bool
    @Binding var webViewRef: WKWebView?

    func makeCoordinator() -> Coordinator {
        Coordinator(parent: self)
    }

    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        cfg.websiteDataStore = .default()
        cfg.allowsInlineMediaPlayback = true
        let wv = WKWebView(frame: .zero, configuration: cfg)
        wv.customUserAgent = BookSourceEngine.defaultUserAgent
        wv.navigationDelegate = context.coordinator
        wv.allowsBackForwardNavigationGestures = true
        DispatchQueue.main.async { self.webViewRef = wv }
        if let url = URL(string: BookSourceEngine.normalizeUrl(initialUrl)) {
            wv.load(URLRequest(url: url))
        }
        return wv
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKNavigationDelegate {
        let parent: ArchiveWKWebView
        init(parent: ArchiveWKWebView) { self.parent = parent }

        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            parent.isLoading = true
            parent.canGoBack = webView.canGoBack
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            parent.isLoading = false
            parent.canGoBack = webView.canGoBack
            parent.currentUrl = webView.url?.absoluteString ?? ""
            WKWebsiteDataStore.default().httpCookieStore.getAllCookies { cookies in
                for c in cookies { HTTPCookieStorage.shared.setCookie(c) }
            }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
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
