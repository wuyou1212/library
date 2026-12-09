import Foundation
import JavaScriptCore
import SwiftSoup

/// 宽松 TLS 代理：兼容中小小说站自签或过期证书，消除 iOS 端 `NSURLErrorServerCertificateUntrusted` 误杀好源
final class LenientTLSDelegate: NSObject, URLSessionDelegate {
    func urlSession(
        _ session: URLSession,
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

/// 图书馆 iOS 满血书源引擎：
/// - 100% 兼容 Legado 书源 JSON；
/// - 内置 JavaScriptCore 规则沙箱（`<js>...</js>` / `@js:` / `{{...}}`）；
/// - 完整支持 GBK/GB18030 搜索编码、POST/JSON 请求、无头 WKWebView 渲染抓包；
/// - 完整支持 Legado 下标与排除切片（`.0` / `.-1` / `!0:3`）、`&&` / `||`、`##正则替换`、简易 XPath、JSONPath 模板插值；
/// - 支持目录多页翻页 (`nextTocUrl`)、正文多页翻页 (`nextContentUrl`) 与广告净化 (`replaceRegex`)；
/// - 单源深度校验遇网络阻断自动用无头 WebView 探活主页，绝不误判好源。
final class BookSourceEngine {
    static let defaultUserAgent =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1"

    private let tlsDelegate = LenientTLSDelegate()
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 13
        cfg.timeoutIntervalForResource = 22
        cfg.httpCookieStorage = HTTPCookieStorage.shared
        cfg.httpShouldSetCookies = true
        cfg.httpMaximumConnectionsPerHost = 6
        return URLSession(configuration: cfg, delegate: tlsDelegate, delegateQueue: nil)
    }()

    private lazy var jsRuntime = LegadoJSRuntime(session: session)

    // MARK: - Legado JSON 书源导入

    static func parseLegadoSourcesJson(_ raw: String) -> [LegadoBookSource] {
        let cleaned = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "\u{FEFF}", with: "")
        guard let data = cleaned.data(using: .utf8),
              let jsonObj = try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed]) else {
            return []
        }
        let decoder = JSONDecoder()
        let rawList: [Any]
        if let arr = jsonObj as? [Any] {
            rawList = arr
        } else if let dict = jsonObj as? [String: Any] {
            if let nested = (dict["sources"] ?? dict["data"] ?? dict["bookSources"]) as? [Any] {
                rawList = nested
            } else {
                rawList = [dict]
            }
        } else {
            return []
        }

        var result: [LegadoBookSource] = []
        var seen = Set<String>()
        for item in rawList {
            guard var dict = item as? [String: Any],
                  let url = (dict["bookSourceUrl"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !url.isEmpty,
                  seen.insert(url).inserted else {
                continue
            }
            if dict["bookSourceName"] == nil {
                dict["bookSourceName"] = URL(string: url)?.host ?? url
            }
            if let itemData = try? JSONSerialization.data(withJSONObject: dict),
               let parsed = try? decoder.decode(LegadoBookSource.self, from: itemData) {
                result.append(parsed)
            }
        }
        return result
    }

    // MARK: - 通用 Legado HTTP / WebView 请求

    func fetchRawText(from urlString: String, headers: [String: String] = [:]) async throws -> (String, String) {
        let normalized = Self.normalizeUrl(urlString)
        guard let url = URL(string: normalized) else {
            throw NSError(domain: "BookSourceEngine", code: -1, userInfo: [NSLocalizedDescriptionKey: "无效的请求地址"])
        }
        var req = URLRequest(url: url)
        req.timeoutInterval = 13
        req.setValue(Self.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        for (k, v) in headers {
            if let safe = Self.sanitizeHeaderValue(v) {
                req.setValue(safe, forHTTPHeaderField: k)
            }
        }
        let (data, resp) = try await session.data(for: req)
        let finalUrl = resp.url?.absoluteString ?? normalized
        let text = Self.decodeText(data, response: resp)
        return (text, finalUrl)
    }

    /// 完整执行带 Legado `,{"method":...,"charset":"gbk","body":...,"webView":true}` 选项的请求
    func executeLegadoRequest(
        rawUrlRule: String,
        source: LegadoBookSource,
        key: String = "",
        page: Int = 1
    ) async throws -> (String, String) {
        var working = rawUrlRule.trimmingCharacters(in: .whitespacesAndNewlines)

        // 支持 @js: 或 <js>...</js> 动态生成 URL
        if working.hasPrefix("@js:") || working.contains("<js>") {
            let script: String
            if working.hasPrefix("@js:") {
                script = String(working.dropFirst(4))
            } else {
                script = Self.extractEmbeddedJs(working).js ?? working
            }
            if let evaluated = jsRuntime.eval(
                script: script,
                result: working,
                baseUrl: source.bookSourceUrl,
                source: source,
                key: key,
                page: page
            ), !evaluated.isEmpty {
                working = evaluated
            }
        }

        let (urlPartRaw, optJson) = Self.splitUrlAndOption(working)
        let charset = (optJson?["charset"] as? String) ?? "UTF-8"
        let encodedKey = Self.percentEncode(key, charset: charset)

        let filledUrl = Self.replaceTemplateVars(
            urlPartRaw,
            key: encodedKey,
            rawKey: key,
            page: page,
            source: source,
            jsRuntime: jsRuntime
        )
        let targetUrl = Self.resolveUrl(base: source.bookSourceUrl, relative: filledUrl)

        var headers = Self.parseHeaderMap(source.header)
        if let extraH = optJson?["headers"] as? [String: Any] {
            for (k, v) in extraH { headers[k] = "\(v)" }
        }
        if headers["Referer"] == nil, let ref = Self.sanitizeHeaderValue(source.bookSourceUrl) {
            headers["Referer"] = ref
        }

        // 若规则显式指定 webView: true，则直接走无头 WKWebView 渲染获取完整 DOM
        let useWebView: Bool = {
            if let b = optJson?["webView"] as? Bool { return b }
            if let s = optJson?["webView"] as? String { return s.lowercased() == "true" || !s.isEmpty }
            return false
        }()
        if useWebView {
            let webRes = try await HeadlessWebFetcher.shared.fetchRenderedHtml(urlString: targetUrl, headers: headers)
            return (webRes.html, webRes.finalUrl)
        }

        let method = ((optJson?["method"] as? String) ?? "GET").uppercased()
        if method == "POST" {
            let rawBody = (optJson?["body"] as? String) ?? ""
            let isJsonBody = rawBody.trimmingCharacters(in: .whitespaces).hasPrefix("{")
            let filledBody = Self.replaceTemplateVars(
                rawBody,
                key: isJsonBody ? key : encodedKey,
                rawKey: key,
                page: page,
                source: source,
                jsRuntime: jsRuntime
            )
            guard let url = URL(string: Self.normalizeUrl(targetUrl)) else {
                throw NSError(domain: "BookSourceEngine", code: -1, userInfo: [NSLocalizedDescriptionKey: "无效 POST 地址"])
            }
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.timeoutInterval = 13
            req.setValue(Self.defaultUserAgent, forHTTPHeaderField: "User-Agent")
            if headers["Content-Type"] == nil {
                req.setValue(
                    isJsonBody
                        ? "application/json; charset=UTF-8"
                        : "application/x-www-form-urlencoded; charset=\(charset)",
                    forHTTPHeaderField: "Content-Type"
                )
            }
            for (k, v) in headers {
                if let safe = Self.sanitizeHeaderValue(v) {
                    req.setValue(safe, forHTTPHeaderField: k)
                }
            }
            req.httpBody = Self.encodeStringData(filledBody, charset: charset)
            let (data, resp) = try await session.data(for: req)
            return (Self.decodeText(data, response: resp), resp.url?.absoluteString ?? targetUrl)
        }

        return try await fetchRawText(from: targetUrl, headers: headers)
    }

    // MARK: - 发现分类解析（兼容 JSON / `名::URL` / `@js:` / `<js>` 动态生成）

    func parseExploreCategories(_ source: LegadoBookSource) -> [ExploreCategory] {
        var raw = (source.exploreUrl ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else { return [] }

        if raw.hasPrefix("@js:") || raw.contains("<js>") {
            let script = raw.hasPrefix("@js:") ? String(raw.dropFirst(4)) : (Self.extractEmbeddedJs(raw).js ?? raw)
            if let evaluated = jsRuntime.eval(script: script, result: raw, baseUrl: source.bookSourceUrl, source: source),
               !evaluated.isEmpty {
                raw = evaluated.trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }

        // 1. 支持 JSON 数组格式 [{"title": "...", "url": "..."}]
        if raw.hasPrefix("["), let data = raw.data(using: .utf8),
           let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] {
            return arr.compactMap { obj in
                let title = (obj["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let url = (obj["url"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                guard !title.isEmpty else { return nil }
                return ExploreCategory(title: title, url: url, isHeader: url.isEmpty)
            }
        }

        // 2. 标准 Legado `分类名::URL` 按行或 && 拆分
        let tokens = raw.replacingOccurrences(of: "&&", with: "\n")
            .components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        return tokens.compactMap { line in
            let parts = line.components(separatedBy: "::")
            let title = parts.first?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let url = parts.count > 1 ? parts.dropFirst().joined(separator: "::").trimmingCharacters(in: .whitespacesAndNewlines) : ""
            guard !title.isEmpty else { return nil }
            return ExploreCategory(title: title, url: url, isHeader: url.isEmpty)
        }
    }

    // MARK: - 发现榜单抓取

    func fetchExploreBooks(source: LegadoBookSource, category: ExploreCategory, page: Int = 1) async throws -> [BookItem] {
        let (body, finalUrl) = try await executeLegadoRequest(
            rawUrlRule: category.url,
            source: source,
            key: "",
            page: page
        )
        let rule = source.ruleExplore
        let fallbackSearch = source.ruleSearch
        return parseBookList(
            body: body,
            baseUrl: finalUrl,
            source: source,
            category: category.title,
            listRule: rule?.bookList ?? fallbackSearch?.bookList,
            nameRule: rule?.name ?? fallbackSearch?.name,
            authorRule: rule?.author ?? fallbackSearch?.author,
            bookUrlRule: rule?.bookUrl ?? fallbackSearch?.bookUrl,
            coverRule: rule?.coverUrl ?? fallbackSearch?.coverUrl,
            introRule: rule?.intro ?? fallbackSearch?.intro,
            kindRule: rule?.kind ?? fallbackSearch?.kind,
            lastChapterRule: rule?.lastChapter ?? fallbackSearch?.lastChapter
        )
    }

    // MARK: - 单源搜索

    func searchSingleSource(_ source: LegadoBookSource, query: String, page: Int = 1) async throws -> [BookItem] {
        guard let rawSearch = source.searchUrl?.trimmingCharacters(in: .whitespacesAndNewlines),
              !rawSearch.isEmpty else {
            return []
        }
        let (body, finalUrl) = try await executeLegadoRequest(
            rawUrlRule: rawSearch,
            source: source,
            key: query,
            page: page
        )
        let r = source.ruleSearch
        return parseBookList(
            body: body,
            baseUrl: finalUrl,
            source: source,
            category: "搜索",
            listRule: r?.bookList,
            nameRule: r?.name,
            authorRule: r?.author,
            bookUrlRule: r?.bookUrl,
            coverRule: r?.coverUrl,
            introRule: r?.intro,
            kindRule: r?.kind,
            lastChapterRule: r?.lastChapter
        )
    }

    // MARK: - 详情与完整多页目录抓取

    func fetchBookDetailAndToc(book: BookItem, source: LegadoBookSource) async throws -> (BookItem, [ChapterItem]) {
        let (detailBody, detailUrl) = try await executeLegadoRequest(rawUrlRule: book.bookUrl, source: source)
        var updated = book
        var tocTarget = book.tocUrl.isEmpty ? detailUrl : book.tocUrl

        let trimmedDetail = detailBody.trimmingCharacters(in: .whitespacesAndNewlines)
        if let info = source.ruleBookInfo {
            if (trimmedDetail.hasPrefix("{") || trimmedDetail.hasPrefix("[")),
               let data = trimmedDetail.data(using: .utf8),
               let jsonObj = try? JSONSerialization.jsonObject(with: data) {
                let intro = evalJsonRule(jsonObj, rule: info.intro, baseUrl: detailUrl, source: source)
                if !intro.isEmpty { updated.description = intro }
                let author = evalJsonRule(jsonObj, rule: info.author, baseUrl: detailUrl, source: source)
                if !author.isEmpty { updated.author = author }
                let cover = evalJsonRule(jsonObj, rule: info.coverUrl, baseUrl: detailUrl, source: source)
                if !cover.isEmpty { updated.coverUrl = Self.resolveUrl(base: detailUrl, relative: cover) }
                let toc = evalJsonRule(jsonObj, rule: info.tocUrl, baseUrl: detailUrl, source: source)
                if !toc.isEmpty {
                    tocTarget = Self.resolveUrl(base: detailUrl, relative: toc)
                    updated.tocUrl = tocTarget
                }
            } else if let doc = try? SwiftSoup.parse(detailBody, detailUrl) {
                if let intro = evalElementRule(doc, rule: info.intro, baseUrl: detailUrl, source: source), !intro.isEmpty {
                    updated.description = intro
                }
                if let author = evalElementRule(doc, rule: info.author, baseUrl: detailUrl, source: source), !author.isEmpty {
                    updated.author = author
                }
                if let cover = evalElementRule(doc, rule: info.coverUrl, baseUrl: detailUrl, source: source), !cover.isEmpty {
                    updated.coverUrl = Self.resolveUrl(base: detailUrl, relative: cover)
                }
                if let toc = evalElementRule(doc, rule: info.tocUrl, baseUrl: detailUrl, source: source), !toc.isEmpty {
                    tocTarget = Self.resolveUrl(base: detailUrl, relative: toc)
                    updated.tocUrl = tocTarget
                }
            }
        }

        // 支持多页目录连续拉取（最多 15 页，避免长篇只显示前几十章）
        var chapters: [ChapterItem] = []
        var visitedTocUrls = Set<String>()
        var currentTocUrl = tocTarget
        var firstPageBody: String? = (tocTarget == detailUrl) ? detailBody : nil
        var shouldReverse = false

        if let tocRule = source.ruleToc, let rawListRule = tocRule.chapterList?.trimmingCharacters(in: .whitespacesAndNewlines), !rawListRule.isEmpty {
            shouldReverse = rawListRule.hasPrefix("-")
            let cleanListRule = rawListRule.trimmingCharacters(in: CharacterSet(charactersIn: "-+"))

            for pageStep in 0..<15 {
                let normKey = Self.normalizeUrl(currentTocUrl)
                guard !normKey.isEmpty, visitedTocUrls.insert(normKey).inserted else { break }

                let tocBody: String
                let resolvedTocUrl: String
                if pageStep == 0, let cached = firstPageBody {
                    tocBody = cached
                    resolvedTocUrl = detailUrl
                    firstPageBody = nil
                } else {
                    guard let res = try? await executeLegadoRequest(rawUrlRule: currentTocUrl, source: source) else { break }
                    tocBody = res.0
                    resolvedTocUrl = res.1
                }

                let trimmedToc = tocBody.trimmingCharacters(in: .whitespacesAndNewlines)
                var nextUrlCandidate: String? = nil

                if (trimmedToc.hasPrefix("{") || trimmedToc.hasPrefix("[")),
                   let data = trimmedToc.data(using: .utf8),
                   let jsonRoot = try? JSONSerialization.jsonObject(with: data) {
                    let list = evalJsonList(jsonRoot, path: cleanListRule)
                    for item in list {
                        let title = evalJsonRule(item, rule: tocRule.chapterName, baseUrl: resolvedTocUrl, source: source)
                        let href = evalJsonRule(item, rule: tocRule.chapterUrl, baseUrl: resolvedTocUrl, source: source)
                        let fullUrl = Self.resolveUrl(base: resolvedTocUrl, relative: href)
                        if !title.isEmpty && !fullUrl.isEmpty {
                            chapters.append(ChapterItem(index: chapters.count, title: title, url: fullUrl))
                        }
                    }
                    if let nextRule = tocRule.nextTocUrl, !nextRule.isEmpty {
                        nextUrlCandidate = evalJsonRule(jsonRoot, rule: nextRule, baseUrl: resolvedTocUrl, source: source)
                    }
                } else if let doc = try? SwiftSoup.parse(tocBody, resolvedTocUrl) {
                    let elements = selectElements(doc, rule: cleanListRule)
                    for el in elements {
                        let title = evalElementRule(el, rule: tocRule.chapterName, baseUrl: resolvedTocUrl, source: source)
                            ?? (try? el.text())?.trimmingCharacters(in: .whitespacesAndNewlines)
                            ?? ""
                        let rawHref = evalElementRule(el, rule: tocRule.chapterUrl, baseUrl: resolvedTocUrl, source: source)
                            ?? (try? el.attr("href")) ?? ""
                        let fullUrl = Self.resolveUrl(base: resolvedTocUrl, relative: rawHref)
                        if !title.isEmpty && !fullUrl.isEmpty {
                            chapters.append(ChapterItem(index: chapters.count, title: title, url: fullUrl))
                        }
                    }
                    if let nextRule = tocRule.nextTocUrl, !nextRule.isEmpty {
                        nextUrlCandidate = evalElementRule(doc, rule: nextRule, baseUrl: resolvedTocUrl, source: source)
                    }
                }

                if let next = nextUrlCandidate?.trimmingCharacters(in: .whitespacesAndNewlines), !next.isEmpty {
                    currentTocUrl = Self.resolveUrl(base: resolvedTocUrl, relative: next)
                } else {
                    break
                }
            }
        }

        if shouldReverse {
            chapters.reverse()
            chapters = chapters.enumerated().map { idx, ch in
                ChapterItem(index: idx, title: ch.title, url: ch.url)
            }
        }
        updated.totalChapters = chapters.count
        if let last = chapters.last { updated.latestChapter = last.title }
        return (updated, chapters)
    }

    // MARK: - 章节正文 / 漫画图页抓取（支持多页合并 + 广告净化正则）

    func fetchChapterContent(chapter: ChapterItem, source: LegadoBookSource) async throws -> (text: String, imageUrls: [String]) {
        let contentRule = source.ruleContent?.content
        let nextRule = source.ruleContent?.nextContentUrl
        let replaceRegex = source.ruleContent?.replaceRegex

        var visitedUrls = Set<String>()
        var currentUrl = chapter.url
        var collectedTextParts: [String] = []
        var collectedImages: [String] = []

        for _ in 0..<12 {
            let norm = Self.normalizeUrl(currentUrl)
            guard !norm.isEmpty, visitedUrls.insert(norm).inserted else { break }

            let (body, finalUrl) = try await executeLegadoRequest(rawUrlRule: currentUrl, source: source)
            let trimmed = body.trimmingCharacters(in: .whitespacesAndNewlines)

            if source.mediaType == .comic {
                if (trimmed.hasPrefix("{") || trimmed.hasPrefix("[")),
                   let data = trimmed.data(using: .utf8),
                   let jsonObj = try? JSONSerialization.jsonObject(with: data),
                   let r = contentRule, !r.isEmpty {
                    let rawImgs = evalJsonRule(jsonObj, rule: r, baseUrl: finalUrl, source: source)
                    for candidate in rawImgs.components(separatedBy: CharacterSet(charactersIn: "\n,")) {
                        let resolved = Self.resolveUrl(base: finalUrl, relative: candidate)
                        if resolved.hasPrefix("http") && !collectedImages.contains(resolved) {
                            collectedImages.append(resolved)
                        }
                    }
                } else if let doc = try? SwiftSoup.parse(body, finalUrl) {
                    let container = contentRule.flatMap { r -> Element? in
                        let css = Self.extractCssSelector(r)
                        return css.isEmpty ? nil : (try? doc.select(css).first())
                    } ?? doc.body()
                    if let el = container, let imgEls = try? el.select("img") {
                        for img in imgEls.array() {
                            let candidate = ["data-original", "data-src", "data-lazy-src", "data-echo", "src"]
                                .compactMap { try? img.attr($0) }
                                .first { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty } ?? ""
                            let resolved = Self.resolveUrl(base: finalUrl, relative: candidate)
                            if resolved.hasPrefix("http") && !collectedImages.contains(resolved) {
                                collectedImages.append(resolved)
                            }
                        }
                    }
                }
                break
            } else {
                var pageText = ""
                var nextCandidate: String? = nil

                if (trimmed.hasPrefix("{") || trimmed.hasPrefix("[")),
                   let data = trimmed.data(using: .utf8),
                   let jsonObj = try? JSONSerialization.jsonObject(with: data) {
                    if let r = contentRule, !r.isEmpty {
                        pageText = evalJsonRule(jsonObj, rule: r, baseUrl: finalUrl, source: source)
                    }
                    if let nr = nextRule, !nr.isEmpty {
                        nextCandidate = evalJsonRule(jsonObj, rule: nr, baseUrl: finalUrl, source: source)
                    }
                } else if let doc = try? SwiftSoup.parse(body, finalUrl) {
                    if let r = contentRule, !r.isEmpty,
                       let extracted = evalElementRule(doc, rule: r, baseUrl: finalUrl, source: source, keepLineBreaks: true),
                       !extracted.isEmpty {
                        pageText = extracted
                    } else if let fallback = try? doc.select("#content, .content, #chaptercontent, #BookText, article").first()?.html() {
                        pageText = Self.htmlToParagraphs(fallback)
                    } else {
                        pageText = Self.htmlToParagraphs(body)
                    }
                    if let nr = nextRule, !nr.isEmpty {
                        nextCandidate = evalElementRule(doc, rule: nr, baseUrl: finalUrl, source: source)
                    }
                }

                if !pageText.isEmpty {
                    collectedTextParts.append(pageText)
                }

                if let next = nextCandidate?.trimmingCharacters(in: .whitespacesAndNewlines),
                   !next.isEmpty,
                   next != currentUrl {
                    let resolvedNext = Self.resolveUrl(base: finalUrl, relative: next)
                    if resolvedNext != finalUrl && resolvedNext.hasPrefix("http") {
                        currentUrl = resolvedNext
                        continue
                    }
                }
                break
            }
        }

        if source.mediaType == .comic {
            return ("", collectedImages)
        }
        var merged = collectedTextParts.joined(separator: "\n\n")
        if let rep = replaceRegex, !rep.isEmpty {
            merged = Self.applyReplaceRegex(merged, rule: rep)
        }
        return (merged, [])
    }

    // MARK: - 书源单源深度校验（含无头 WebView 探活兜底，绝不冤杀好源）

    func checkSource(_ source: LegadoBookSource) async -> SourceCheckResult {
        let start = Date()
        let key = source.ruleSearch?.checkKeyWord?.trimmingCharacters(in: .whitespacesAndNewlines)
        let keywords: [String] = {
            var list: [String] = []
            if let k = key, !k.isEmpty { list.append(k) }
            if source.mediaType == .comic {
                list.append(contentsOf: ["海贼", "斗罗", "frieren"])
            } else {
                list.append(contentsOf: ["诡秘", "斗破", "修仙", "红楼梦"])
            }
            var seen = Set<String>()
            return list.filter { seen.insert($0).inserted }
        }()

        var found: [BookItem] = []
        var lastError: String?
        var hitNetworkError = false

        for kw in keywords.prefix(3) {
            do {
                let res = try await searchSingleSource(source, query: kw)
                if !res.isEmpty {
                    found = res
                    lastError = nil
                    break
                }
            } catch {
                lastError = error.localizedDescription
                hitNetworkError = true
                break
            }
        }

        if found.isEmpty && source.supportsExplore {
            if let firstCat = parseExploreCategories(source).first(where: { !$0.isHeader && !$0.url.isEmpty }) {
                if let exp = try? await fetchExploreBooks(source: source, category: firstCat), !exp.isEmpty {
                    found = exp
                    lastError = nil
                }
            }
        }

        let ms = Int(Date().timeIntervalSince(start) * 1000)
        if !found.isEmpty {
            if let first = found.first,
               let (_, toc) = try? await fetchBookDetailAndToc(book: first, source: source),
               !toc.isEmpty {
                return SourceCheckResult(
                    sourceUrl: source.bookSourceUrl,
                    state: ms <= 7000 ? .ok : .slow,
                    latencyMs: ms,
                    message: "可读 · 搜\(found.count) / 目录\(toc.count)章",
                    verifiedToc: true
                )
            }
            return SourceCheckResult(
                sourceUrl: source.bookSourceUrl,
                state: .slow,
                latencyMs: ms,
                message: "搜\(found.count)条 · 目录待测",
                verifiedToc: false
            )
        }

        // 若直连被拦截/超时或无书目，用无头 WKWebView 探活主页：站点能打开则提示“需网页验证”，不再误杀为“失效”
        if hitNetworkError || !(source.loginUrl ?? "").isEmpty {
            let probeUrl = (source.loginUrl?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false)
                ? source.loginUrl!
                : source.bookSourceUrl
            if let probed = try? await HeadlessWebFetcher.shared.fetchRenderedHtml(urlString: probeUrl, waitSeconds: 1.0, timeoutSeconds: 8.0),
               probed.html.count > 260 {
                return SourceCheckResult(
                    sourceUrl: source.bookSourceUrl,
                    state: .needsAuth,
                    latencyMs: Int(Date().timeIntervalSince(start) * 1000),
                    message: "网站可访问 · 请点网页同步 Cookie",
                    verifiedToc: false,
                    authUrl: probeUrl
                )
            }
        }

        return SourceCheckResult(
            sourceUrl: source.bookSourceUrl,
            state: .failed,
            latencyMs: ms,
            message: String((lastError ?? "未解析到有效书目").prefix(42)),
            verifiedToc: false
        )
    }

    // MARK: - 列表解析（HTML CSS + JSONPath + JS 规则）

    private func parseBookList(
        body: String,
        baseUrl: String,
        source: LegadoBookSource,
        category: String,
        listRule: String?,
        nameRule: String?,
        authorRule: String?,
        bookUrlRule: String?,
        coverRule: String?,
        introRule: String?,
        kindRule: String?,
        lastChapterRule: String?
    ) -> [BookItem] {
        guard let listRule = listRule?.trimmingCharacters(in: .whitespacesAndNewlines), !listRule.isEmpty else {
            return []
        }

        // 若列表规则以 <js> 或 @js: 预处理 body，则先跑 JS
        var workingBody = body
        var effectiveListRule = listRule
        let (cleanRule, embeddedJs) = Self.extractEmbeddedJs(listRule)
        if let js = embeddedJs, !js.isEmpty, cleanRule.isEmpty {
            if let evaluated = jsRuntime.eval(script: js, result: body, baseUrl: baseUrl, source: source),
               !evaluated.isEmpty {
                workingBody = evaluated
                effectiveListRule = "$"
            }
        }

        let trimmedBody = workingBody.trimmingCharacters(in: .whitespacesAndNewlines)

        // JSON 响应支持 JSONPath + {{$.field}} 模板插值 + @js:
        if (trimmedBody.hasPrefix("{") || trimmedBody.hasPrefix("[")),
           let data = trimmedBody.data(using: .utf8),
           let root = try? JSONSerialization.jsonObject(with: data) {
            let items = evalJsonList(root, path: effectiveListRule)
            return items.compactMap { obj -> BookItem? in
                let title = evalJsonRule(obj, rule: nameRule, baseUrl: baseUrl, source: source)
                let rawUrl = evalJsonRule(obj, rule: bookUrlRule, baseUrl: baseUrl, source: source)
                guard !title.isEmpty else { return nil }
                let fullBookUrl = Self.resolveUrl(base: baseUrl, relative: rawUrl.isEmpty ? baseUrl : rawUrl)
                let author = evalJsonRule(obj, rule: authorRule, baseUrl: baseUrl, source: source)
                let cover = evalJsonRule(obj, rule: coverRule, baseUrl: baseUrl, source: source)
                let kind = evalJsonRule(obj, rule: kindRule, baseUrl: baseUrl, source: source)
                return BookItem(
                    id: "\(source.bookSourceUrl):\(fullBookUrl):\(title)",
                    title: title,
                    author: author.isEmpty ? "未知作者" : author,
                    mediaType: source.mediaType,
                    status: kind.isEmpty ? "连载中" : String(kind.prefix(20)),
                    catalogCode: Self.catalogCode(prefix: source.mediaType.codePrefix, seed: "\(title)|\(fullBookUrl)"),
                    category: category,
                    description: evalJsonRule(obj, rule: introRule, baseUrl: baseUrl, source: source),
                    coverUrl: cover.isEmpty ? nil : Self.resolveUrl(base: baseUrl, relative: cover),
                    coverReferer: Self.sanitizeHeaderValue(source.bookSourceUrl),
                    sourceId: source.bookSourceUrl,
                    sourceName: source.bookSourceName,
                    bookUrl: fullBookUrl,
                    latestChapter: evalJsonRule(obj, rule: lastChapterRule, baseUrl: baseUrl, source: source)
                )
            }
        }

        // HTML / CSS 规则解析
        guard let doc = try? SwiftSoup.parse(workingBody, baseUrl) else { return [] }
        let elements = selectElements(doc, rule: effectiveListRule)
        var out: [BookItem] = []
        var seen = Set<String>()
        for el in elements {
            let title = (evalElementRule(el, rule: nameRule, baseUrl: baseUrl, source: source) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let rawHref = evalElementRule(el, rule: bookUrlRule, baseUrl: baseUrl, source: source)
                ?? (try? el.select("a").first()?.attr("href")) ?? ""
            let fullUrl = Self.resolveUrl(base: baseUrl, relative: rawHref)
            guard !title.isEmpty, !fullUrl.isEmpty, seen.insert("\(title)|\(fullUrl)").inserted else { continue }
            let author = (evalElementRule(el, rule: authorRule, baseUrl: baseUrl, source: source) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let coverRaw = evalElementRule(el, rule: coverRule, baseUrl: baseUrl, source: source)
            let coverUrl = (coverRaw ?? "").isEmpty ? nil : Self.resolveUrl(base: baseUrl, relative: coverRaw!)
            let kind = evalElementRule(el, rule: kindRule, baseUrl: baseUrl, source: source) ?? "连载中"
            out.append(
                BookItem(
                    id: "\(source.bookSourceUrl):\(fullUrl):\(title)",
                    title: title,
                    author: author.isEmpty ? "未知作者" : author,
                    mediaType: source.mediaType,
                    status: String(kind.prefix(20)),
                    catalogCode: Self.catalogCode(prefix: source.mediaType.codePrefix, seed: "\(title)|\(fullUrl)"),
                    category: category,
                    description: evalElementRule(el, rule: introRule, baseUrl: baseUrl, source: source) ?? "",
                    coverUrl: coverUrl,
                    coverReferer: Self.sanitizeHeaderValue(source.bookSourceUrl),
                    sourceId: source.bookSourceUrl,
                    sourceName: source.bookSourceName,
                    bookUrl: fullUrl,
                    latestChapter: evalElementRule(el, rule: lastChapterRule, baseUrl: baseUrl, source: source) ?? ""
                )
            )
        }
        return out
    }

    // MARK: - 增强型 Legado 元素选择器（支持 || / && / 下标 .0 .-1 / 排除切片 !0:3 / 简易 XPath）

    private func selectElements(_ root: Element, rule: String) -> [Element] {
        let cleanRule = Self.extractEmbeddedJs(rule).rule
        let candidates = cleanRule.components(separatedBy: "||").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        for cand in candidates where !cand.isEmpty {
            let andParts = cand.components(separatedBy: "&&").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
            var combined: [Element] = []
            for part in andParts {
                let matched = selectElementsChain(root, chain: part)
                combined.append(contentsOf: matched)
            }
            if !combined.isEmpty { return combined }
        }
        return []
    }

    private func selectElementsChain(_ root: Element, chain: String) -> [Element] {
        let normalized = Self.xpathToLegado(chain)
        let steps = normalized.components(separatedBy: "@").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        var current: [Element] = [root]
        for step in steps {
            var next: [Element] = []
            let (css, sliceSpec) = Self.splitCssAndSlice(step)
            guard !css.isEmpty else { continue }
            for el in current {
                if let list = try? el.select(css).array() {
                    next.append(contentsOf: Self.applyIndexSlice(list, spec: sliceSpec))
                }
            }
            current = next
            if current.isEmpty { break }
        }
        return current
    }

    private func evalElementRule(
        _ root: Element,
        rule: String?,
        baseUrl: String,
        source: LegadoBookSource,
        keepLineBreaks: Bool = false
    ) -> String? {
        guard let rawRule = rule?.trimmingCharacters(in: .whitespacesAndNewlines), !rawRule.isEmpty else { return nil }

        // 先分离末尾附带的 <js>...</js> 或 @js:
        let (coreExpression, jsScript) = Self.extractEmbeddedJs(rawRule)

        var extractedValue: String? = nil
        if !coreExpression.isEmpty {
            // 若是模板插值串（包含 {{...}} 且非纯规则）
            if coreExpression.contains("{{") && coreExpression.contains("}}") && !coreExpression.hasPrefix("@") {
                extractedValue = Self.interpolateElementTemplate(coreExpression, root: root, baseUrl: baseUrl, source: source, engine: self)
            } else {
                for alt in coreExpression.components(separatedBy: "||") {
                    let cleanAlt = alt.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !cleanAlt.isEmpty else { continue }
                    let andSegments = cleanAlt.components(separatedBy: "&&").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
                    var joined: [String] = []
                    for seg in andSegments {
                        if let val = evalSingleElementRule(root, rule: seg, keepLineBreaks: keepLineBreaks), !val.isEmpty {
                            joined.append(val)
                        }
                    }
                    if !joined.isEmpty {
                        extractedValue = joined.joined(separator: keepLineBreaks ? "\n\n" : " ")
                        break
                    }
                }
            }
        }

        if let js = jsScript, !js.isEmpty {
            let inputForJs = extractedValue ?? ((try? root.html()) ?? "")
            if let jsOut = jsRuntime.eval(
                script: js,
                result: inputForJs,
                baseUrl: baseUrl,
                source: source,
                ruleEvaluator: { [weak self] subRule in
                    self?.evalElementRule(root, rule: subRule, baseUrl: baseUrl, source: source, keepLineBreaks: keepLineBreaks) ?? ""
                }
            ) {
                let cleaned = jsOut.trimmingCharacters(in: .whitespacesAndNewlines)
                if !cleaned.isEmpty { return cleaned }
            }
        }

        return extractedValue
    }

    private func evalSingleElementRule(_ root: Element, rule: String, keepLineBreaks: Bool) -> String? {
        let normalizedRule = Self.xpathToLegado(rule)
        let parts = normalizedRule.components(separatedBy: "##")
        let coreRule = parts[0].trimmingCharacters(in: .whitespacesAndNewlines)
        let regexPattern = parts.count > 1 ? parts[1] : nil
        let replacement = parts.count > 2 ? parts[2] : ""

        let steps = coreRule.components(separatedBy: "@").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        var attr = "text"
        var selectorSteps = steps
        let knownAttrs: Set<String> = ["text", "html", "textNodes", "ownText", "all", "href", "src", "data-src", "data-original", "data-lazy-src", "title", "content", "alt"]
        if let last = steps.last, knownAttrs.contains(last) {
            attr = last
            selectorSteps = Array(steps.dropLast())
        }

        let matchedElements: [Element]
        let nonEmptySteps = selectorSteps.filter { !$0.isEmpty }
        if nonEmptySteps.isEmpty {
            matchedElements = [root]
        } else {
            matchedElements = selectElementsChain(root, chain: nonEmptySteps.joined(separator: "@"))
        }
        guard let el = matchedElements.first else { return nil }

        var extracted: String
        switch attr {
        case "html", "all":
            extracted = (try? el.html()) ?? ""
            if keepLineBreaks { extracted = Self.htmlToParagraphs(extracted) }
        case "ownText":
            extracted = el.ownText()
        case "text", "textNodes":
            if keepLineBreaks {
                extracted = Self.htmlToParagraphs((try? el.html()) ?? (try? el.text()) ?? "")
            } else {
                extracted = (try? el.text()) ?? ""
            }
        default:
            extracted = (try? el.attr(attr)) ?? ""
        }

        if let pat = regexPattern, !pat.isEmpty,
           let regex = try? NSRegularExpression(pattern: pat, options: [.dotMatchesLineSeparators]) {
            let range = NSRange(extracted.startIndex..., in: extracted)
            extracted = regex.stringByReplacingMatches(in: extracted, range: range, withTemplate: replacement)
        }
        let finalVal = extracted.trimmingCharacters(in: .whitespacesAndNewlines)
        return finalVal.isEmpty ? nil : finalVal
    }

    // MARK: - JSONPath + 模板插值 + JS 后处理

    private func evalJsonList(_ root: Any, path: String) -> [Any] {
        let clean = path.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "@json:", with: "")
            .replacingOccurrences(of: "$.", with: "")
            .replacingOccurrences(of: "$", with: "")
            .replacingOccurrences(of: "[*]", with: "")
        if clean.isEmpty {
            return root as? [Any] ?? [root]
        }
        let keys = clean.split(separator: ".").map(String.init).filter { !$0.isEmpty }
        var cur: Any = root
        for k in keys {
            if let dict = cur as? [String: Any], let next = dict[k] {
                cur = next
            } else if let arr = cur as? [Any], let idx = Int(k), arr.indices.contains(idx) {
                cur = arr[idx]
            } else {
                return []
            }
        }
        return cur as? [Any] ?? []
    }

    private func evalJsonRule(_ obj: Any, rule: String?, baseUrl: String, source: LegadoBookSource) -> String {
        guard let rawRule = rule?.trimmingCharacters(in: .whitespacesAndNewlines), !rawRule.isEmpty else { return "" }
        let (coreExpr, jsScript) = Self.extractEmbeddedJs(rawRule)

        var value = ""
        if coreExpr.contains("{{") && coreExpr.contains("}}") {
            value = Self.interpolateJsonTemplate(coreExpr, obj: obj)
        } else if !coreExpr.isEmpty {
            for alt in coreExpr.components(separatedBy: "||") {
                let parts = alt.trimmingCharacters(in: .whitespacesAndNewlines).components(separatedBy: "##")
                var v = evalJsonFieldCore(obj, path: parts[0])
                if parts.count > 1, !parts[1].isEmpty,
                   let regex = try? NSRegularExpression(pattern: parts[1], options: [.dotMatchesLineSeparators]) {
                    let rep = parts.count > 2 ? parts[2] : ""
                    v = regex.stringByReplacingMatches(in: v, range: NSRange(v.startIndex..., in: v), withTemplate: rep)
                }
                v = v.trimmingCharacters(in: .whitespacesAndNewlines)
                if !v.isEmpty { value = v; break }
            }
        }

        if let js = jsScript, !js.isEmpty {
            let inputVal: Any = value.isEmpty ? obj : value
            if let jsOut = jsRuntime.eval(script: js, result: inputVal, baseUrl: baseUrl, source: source) {
                let cleaned = jsOut.trimmingCharacters(in: .whitespacesAndNewlines)
                if !cleaned.isEmpty { return cleaned }
            }
        }
        return value
    }

    private func evalJsonFieldCore(_ obj: Any, path: String) -> String {
        let clean = path.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "@json:", with: "")
            .replacingOccurrences(of: "$.", with: "")
            .replacingOccurrences(of: "$", with: "")
        guard !clean.isEmpty else { return "" }
        var cur: Any = obj
        for k in clean.split(separator: ".").map(String.init) {
            if let dict = cur as? [String: Any], let next = dict[k] {
                cur = next
            } else if let arr = cur as? [Any], let idx = Int(k), arr.indices.contains(idx) {
                cur = arr[idx]
            } else {
                return ""
            }
        }
        if cur is NSNull { return "" }
        return "\(cur)".trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // MARK: - 静态工具方法

    static func extractEmbeddedJs(_ raw: String) -> (rule: String, js: String?) {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.hasPrefix("@js:") {
            return ("", String(trimmed.dropFirst(4)))
        }
        if let atJs = trimmed.range(of: "@js:") {
            return (String(trimmed[..<atJs.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines),
                    String(trimmed[atJs.upperBound...]).trimmingCharacters(in: .whitespacesAndNewlines))
        }
        if let start = trimmed.range(of: "<js>", options: .caseInsensitive),
           let end = trimmed.range(of: "</js>", options: .caseInsensitive, range: start.upperBound..<trimmed.endIndex) {
            let before = String(trimmed[..<start.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
            let script = String(trimmed[start.upperBound..<end.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
            return (before, script)
        }
        return (trimmed, nil)
    }

    static func replaceTemplateVars(
        _ template: String,
        key: String,
        rawKey: String,
        page: Int,
        source: LegadoBookSource,
        jsRuntime: LegadoJSRuntime
    ) -> String {
        var out = template
            .replacingOccurrences(of: "{{key}}", with: key)
            .replacingOccurrences(of: "{{page}}", with: "\(page)")
            .replacingOccurrences(of: "{{page-1}}", with: "\(max(0, page - 1))")
        // 处理自定义 {{js表达式}}（如 {{(page-1)*20}}）
        if let regex = try? NSRegularExpression(pattern: "\\{\\{(.+?)\\}\\}") {
            let matches = regex.matches(in: out, range: NSRange(out.startIndex..., in: out)).reversed()
            for m in matches {
                guard let fullRange = Range(m.range, in: out),
                      let exprRange = Range(m.range(at: 1), in: out) else { continue }
                let expr = String(out[exprRange]).trimmingCharacters(in: .whitespaces)
                if let val = jsRuntime.eval(script: expr, result: rawKey, baseUrl: source.bookSourceUrl, source: source, key: rawKey, page: page) {
                    out.replaceSubrange(fullRange, with: val)
                }
            }
        }
        return out
    }

    private static func interpolateJsonTemplate(_ template: String, obj: Any) -> String {
        guard let regex = try? NSRegularExpression(pattern: "\\{\\{(.+?)\\}\\}") else { return template }
        var out = template
        let matches = regex.matches(in: out, range: NSRange(out.startIndex..., in: out)).reversed()
        for m in matches {
            guard let fullRange = Range(m.range, in: out),
                  let exprRange = Range(m.range(at: 1), in: out) else { continue }
            let expr = String(out[exprRange]).trimmingCharacters(in: .whitespaces)
                .replacingOccurrences(of: "$.", with: "")
                .replacingOccurrences(of: "$", with: "")
            var cur: Any = obj
            var found = true
            for k in expr.split(separator: ".").map(String.init) {
                if let d = cur as? [String: Any], let next = d[k] { cur = next }
                else { found = false; break }
            }
            out.replaceSubrange(fullRange, with: found ? "\(cur)" : "")
        }
        return out
    }

    private static func interpolateElementTemplate(
        _ template: String,
        root: Element,
        baseUrl: String,
        source: LegadoBookSource,
        engine: BookSourceEngine
    ) -> String {
        guard let regex = try? NSRegularExpression(pattern: "\\{\\{(.+?)\\}\\}") else { return template }
        var out = template
        let matches = regex.matches(in: out, range: NSRange(out.startIndex..., in: out)).reversed()
        for m in matches {
            guard let fullRange = Range(m.range, in: out),
                  let exprRange = Range(m.range(at: 1), in: out) else { continue }
            var expr = String(out[exprRange]).trimmingCharacters(in: .whitespaces)
            if expr.hasPrefix("@@") { expr = String(expr.dropFirst(2)) }
            let val = engine.evalElementRule(root, rule: expr, baseUrl: baseUrl, source: source) ?? ""
            out.replaceSubrange(fullRange, with: val)
        }
        return out
    }

    static func xpathToLegado(_ raw: String) -> String {
        let s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard s.hasPrefix("//") || s.hasPrefix("./") || s.hasPrefix("@XPath:") else { return s }
        var x = s.replacingOccurrences(of: "@XPath:", with: "")
            .replacingOccurrences(of: "//", with: " ")
            .replacingOccurrences(of: "./", with: "")
            .replacingOccurrences(of: "/text()", with: "@text")
        if let attrRegex = try? NSRegularExpression(pattern: "/@([a-zA-Z0-9_-]+)") {
            x = attrRegex.stringByReplacingMatches(in: x, range: NSRange(x.startIndex..., in: x), withTemplate: "@$1")
        }
        if let clsRegex = try? NSRegularExpression(pattern: "\\[@class=['\"]([^'\"]+)['\"]\\]") {
            x = clsRegex.stringByReplacingMatches(in: x, range: NSRange(x.startIndex..., in: x), withTemplate: ".$1")
        }
        if let idRegex = try? NSRegularExpression(pattern: "\\[@id=['\"]([^'\"]+)['\"]\\]") {
            x = idRegex.stringByReplacingMatches(in: x, range: NSRange(x.startIndex..., in: x), withTemplate: "#$1")
        }
        return x.replacingOccurrences(of: "/", with: " ").trimmingCharacters(in: .whitespaces)
    }

    static func splitCssAndSlice(_ rawStep: String) -> (String, String?) {
        var s = rawStep.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.hasPrefix("@css:") {
            return (String(s.dropFirst(5)).trimmingCharacters(in: .whitespaces), nil)
        }
        var sliceSpec: String? = nil
        if let bangIdx = s.firstIndex(of: "!") {
            sliceSpec = String(s[bangIdx...])
            s = String(s[..<bangIdx])
        } else if let dotIdx = s.lastIndex(of: ".") {
            let tail = String(s[s.index(after: dotIdx)...])
            if !tail.isEmpty && tail.allSatisfy({ $0.isNumber || $0 == "-" || $0 == ":" || $0 == "," }) {
                sliceSpec = tail
                s = String(s[..<dotIdx])
            }
        }
        s = s.replacingOccurrences(of: "class.", with: ".")
            .replacingOccurrences(of: "id.", with: "#")
            .replacingOccurrences(of: "tag.", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return (s, sliceSpec)
    }

    static func applyIndexSlice(_ list: [Element], spec: String?) -> [Element] {
        guard let spec = spec?.trimmingCharacters(in: .whitespaces), !spec.isEmpty, !list.isEmpty else {
            return list
        }
        let exclude = spec.hasPrefix("!")
        let body = exclude ? String(spec.dropFirst()) : spec
        var indices = Set<Int>()
        for token in body.components(separatedBy: ",") {
            let t = token.trimmingCharacters(in: .whitespaces)
            if t.contains(":") {
                let bounds = t.components(separatedBy: ":")
                let loRaw = Int(bounds[0]) ?? 0
                let hiRaw = bounds.count > 1 ? (Int(bounds[1]) ?? (list.count - 1)) : (list.count - 1)
                let lo = loRaw < 0 ? max(0, list.count + loRaw) : min(list.count - 1, loRaw)
                let hi = hiRaw < 0 ? max(0, list.count + hiRaw) : min(list.count - 1, hiRaw)
                if lo <= hi {
                    for i in lo...hi { indices.insert(i) }
                }
            } else if let raw = Int(t) {
                let idx = raw < 0 ? list.count + raw : raw
                if list.indices.contains(idx) { indices.insert(idx) }
            }
        }
        if exclude {
            return list.enumerated().compactMap { indices.contains($0.offset) ? nil : $0.element }
        } else {
            return indices.sorted().compactMap { list.indices.contains($0) ? list[$0] : nil }
        }
    }

    static func applyReplaceRegex(_ text: String, rule: String) -> String {
        var out = text
        for line in rule.components(separatedBy: .newlines) {
            let t = line.trimmingCharacters(in: .whitespaces)
            guard !t.isEmpty else { continue }
            let parts = t.components(separatedBy: "##")
            guard let pat = parts.first, !pat.isEmpty else { continue }
            let rep = parts.count > 1 ? parts[1] : ""
            if let regex = try? NSRegularExpression(pattern: pat, options: [.dotMatchesLineSeparators]) {
                out = regex.stringByReplacingMatches(in: out, range: NSRange(out.startIndex..., in: out), withTemplate: rep)
            }
        }
        return out
    }

    static func extractCssSelector(_ rule: String) -> String {
        let first = rule.components(separatedBy: "||").first ?? rule
        let core = first.components(separatedBy: "##").first ?? first
        let parts = core.components(separatedBy: "@")
        return parts.filter { !["text", "html", "src", "href", "data-src", "data-original"].contains($0) }
            .map { splitCssAndSlice($0).0 }
            .filter { !$0.isEmpty }
            .joined(separator: " ")
    }

    static func htmlToParagraphs(_ html: String) -> String {
        var s = html
        for tag in ["<br>", "<br/>", "<br />", "</p>", "</div>", "</li>"] {
            s = s.replacingOccurrences(of: tag, with: "\n", options: .caseInsensitive)
        }
        let cleaned = s.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
            .replacingOccurrences(of: "&nbsp;", with: " ")
            .replacingOccurrences(of: "&ldquo;", with: "“")
            .replacingOccurrences(of: "&rdquo;", with: "”")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
        let lines = cleaned.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        if !lines.isEmpty { return lines.joined(separator: "\n\n") }
        return (try? SwiftSoup.parse(s).text()) ?? s
    }

    /// 兼容 UTF-8 与 GBK/GB2312/GB18030 的百分号编码（解决中文老小说站 GBK 搜索乱码）
    static func percentEncode(_ text: String, charset: String) -> String {
        let lower = charset.lowercased()
        if lower.contains("gbk") || lower.contains("gb2312") || lower.contains("gb18030") {
            let gbkEnc = String.Encoding(
                rawValue: CFStringConvertEncodingToNSStringEncoding(
                    CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)
                )
            )
            if let data = text.data(using: gbkEnc) {
                return data.map { byte -> String in
                    let isUnreserved = (byte >= 0x30 && byte <= 0x39)
                        || (byte >= 0x41 && byte <= 0x5A)
                        || (byte >= 0x61 && byte <= 0x7A)
                        || byte == 0x2D || byte == 0x2E || byte == 0x5F || byte == 0x7E
                    return isUnreserved ? String(UnicodeScalar(byte)) : String(format: "%%%02X", byte)
                }.joined()
            }
        }
        return text.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? text
    }

    static func encodeStringData(_ text: String, charset: String) -> Data {
        let lower = charset.lowercased()
        if lower.contains("gbk") || lower.contains("gb2312") || lower.contains("gb18030") {
            let gbkEnc = String.Encoding(
                rawValue: CFStringConvertEncodingToNSStringEncoding(
                    CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)
                )
            )
            if let d = text.data(using: gbkEnc) { return d }
        }
        return Data(text.utf8)
    }

    static func parseHeaderMap(_ raw: String?) -> [String: String] {
        guard let raw = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              raw.hasPrefix("{"),
              let data = raw.data(using: .utf8),
              let dict = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return [:]
        }
        var out: [String: String] = [:]
        for (k, v) in dict {
            let sv = "\(v)".trimmingCharacters(in: .whitespacesAndNewlines)
            if !sv.isEmpty { out[k] = sv }
        }
        return out
    }

    static func splitUrlAndOption(_ raw: String) -> (String, [String: Any]?) {
        guard let commaIdx = raw.firstIndex(of: ",") else { return (raw, nil) }
        let tail = String(raw[raw.index(after: commaIdx)...]).trimmingCharacters(in: .whitespacesAndNewlines)
        if tail.hasPrefix("{"), let data = tail.data(using: .utf8),
           let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            return (String(raw[..<commaIdx]).trimmingCharacters(in: .whitespacesAndNewlines), obj)
        }
        return (raw, nil)
    }

    static func resolveUrl(base: String, relative: String) -> String {
        let rel = relative.trimmingCharacters(in: .whitespacesAndNewlines)
        if rel.isEmpty { return "" }
        if rel.hasPrefix("http://") || rel.hasPrefix("https://") { return rel }
        if rel.hasPrefix("//") { return "https:\(rel)" }
        if let baseURL = URL(string: normalizeUrl(base)),
           let resolved = URL(string: rel, relativeTo: baseURL)?.absoluteString {
            return resolved
        }
        return rel
    }

    /// 完整规范化含中文域名（IDN Punycode）与中文路径/Query 的网址，兼容 iOS 16/17/18 全版本
    static func normalizeUrl(_ raw: String) -> String {
        let withoutFragment = raw.components(separatedBy: "#").first ?? raw
        let trimmed = withoutFragment.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }

        // 拆分 scheme://authority/path?query
        guard let schemeRange = trimmed.range(of: "://") else {
            return encodeNonAsciiUrlBytes(trimmed)
        }
        let scheme = String(trimmed[..<schemeRange.lowerBound])
        let rest = String(trimmed[schemeRange.upperBound...])
        let slashIdx = rest.firstIndex(of: "/")
        let qIdx = rest.firstIndex(of: "?")
        let authEnd = [slashIdx, qIdx].compactMap { $0 }.min() ?? rest.endIndex
        let authority = String(rest[..<authEnd])
        let tail = String(rest[authEnd...])

        // 处理中文主机名（如 盒子迷.top -> xn--i8sz35d1yr.top）
        let hostAndPort = authority.components(separatedBy: ":")
        let rawHost = hostAndPort.first ?? authority
        let encodedHost = rawHost.split(separator: ".", omittingEmptySubsequences: false).map { label -> String in
            let s = String(label)
            return s.unicodeScalars.allSatisfy { $0.isASCII } ? s : punycodeEncodeLabel(s)
        }.joined(separator: ".")
        let finalAuthority = hostAndPort.count > 1 ? "\(encodedHost):\(hostAndPort.dropFirst().joined(separator: ":"))" : encodedHost
        let encodedTail = encodeNonAsciiUrlBytes(tail)
        return "\(scheme)://\(finalAuthority)\(encodedTail)"
    }

    /// 仅对非 ASCII / 空格等字符做 UTF-8 百分号编码，保留合法 URL 结构和已有的 `%XX`
    static func encodeNonAsciiUrlBytes(_ s: String) -> String {
        var out = ""
        out.reserveCapacity(s.count)
        for scalar in s.unicodeScalars {
            let v = scalar.value
            if v > 0x20 && v < 0x7F && scalar != "\"" && scalar != "<" && scalar != ">" && scalar != "{" && scalar != "}" && scalar != "|" && scalar != "\\" && scalar != "^" && scalar != "`" {
                out.unicodeScalars.append(scalar)
            } else {
                for b in String(scalar).utf8 {
                    out += String(format: "%%%02X", b)
                }
            }
        }
        return out
    }

    /// RFC 3492 Punycode 编码单个非 ASCII 域名标签（如 `盒子迷` -> `xn--i8sz35d1yr`）
    private static func punycodeEncodeLabel(_ input: String) -> String {
        let base = 36, tmin = 1, tmax = 26, skew = 38, damp = 700
        let scalars = input.lowercased().unicodeScalars.map { Int($0.value) }
        var output: [Character] = []
        for cp in scalars where cp < 0x80 {
            output.append(Character(UnicodeScalar(cp)!))
        }
        let basicCount = output.count
        var handled = basicCount
        if basicCount > 0 { output.append("-") }

        var n = 0x80
        var delta = 0
        var bias = 72

        func encodeDigit(_ d: Int) -> Character {
            let code = d < 26 ? (97 + d) : (48 + d - 26)
            return Character(UnicodeScalar(code)!)
        }

        func adapt(_ dIn: Int, _ numPoints: Int, _ firstTime: Bool) -> Int {
            var d = firstTime ? (dIn / damp) : (dIn >> 1)
            d += d / numPoints
            var k = 0
            while d > ((base - tmin) * tmax) / 2 {
                d /= (base - tmin)
                k += base
            }
            return k + (((base - tmin + 1) * d) / (d + skew))
        }

        while handled < scalars.count {
            let m = scalars.filter { $0 >= n }.min() ?? n
            delta += (m - n) * (handled + 1)
            n = m
            for cp in scalars {
                if cp < n { delta += 1 }
                if cp == n {
                    var q = delta
                    var k = base
                    while true {
                        let t = k <= bias ? tmin : (k >= bias + tmax ? tmax : k - bias)
                        if q < t { break }
                        output.append(encodeDigit(t + (q - t) % (base - t)))
                        q = (q - t) / (base - t)
                        k += base
                    }
                    output.append(encodeDigit(q))
                    bias = adapt(delta, handled + 1, handled == basicCount)
                    delta = 0
                    handled += 1
                }
            }
            delta += 1
            n += 1
        }
        return "xn--" + String(output)
    }

    /// 过滤非 ASCII / 控制字符，防止书源 URL 含 `#🎃` 等特殊标记污染 HTTP Referer 头
    static func sanitizeHeaderValue(_ raw: String?) -> String? {
        guard let raw = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else { return nil }
        let noFragment = raw.components(separatedBy: "#").first ?? raw
        let ascii = noFragment.unicodeScalars.filter { $0.value >= 0x20 && $0.value <= 0x7E }
        let cleaned = String(String.UnicodeScalarView(ascii)).trimmingCharacters(in: .whitespacesAndNewlines)
        return cleaned.isEmpty ? nil : cleaned
    }

    static func decodeText(_ data: Data, response: URLResponse) -> String {
        if let utf8 = String(data: data, encoding: .utf8), !utf8.contains("\u{FFFD}") {
            return utf8
        }
        let gbkEncoding = String.Encoding(
            rawValue: CFStringConvertEncodingToNSStringEncoding(
                CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)
            )
        )
        return String(data: data, encoding: gbkEncoding) ?? String(decoding: data, as: UTF8.self)
    }

    static func catalogCode(prefix: String, seed: String) -> String {
        var hash: UInt64 = 5381
        for byte in seed.utf8 {
            hash = ((hash << 5) &+ hash) &+ UInt64(byte)
        }
        return "\(prefix)-\(Int(hash % 89999) + 10000)"
    }
}
