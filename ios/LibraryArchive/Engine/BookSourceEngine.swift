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

/// 图书馆 iOS 满血书源引擎（v2.1.0，1:1 复刻 Android `BookSourceEngine.kt`）：
/// - 对齐桌面 Chrome UA + 标准浏览器请求头，防止 PC 书源 302 跳转移动站；
/// - 完整检测 HTTP `202 / 401 / 403 / 429 / 503` 与起点 `probe.js / var buid` / Cloudflare WAF 探针，自动无头 WKWebView 渲染过盾并同步 Cookie，仍受阻则抛出 `SourceVerificationRequiredError` 引导前台验证；
/// - 支持宽松 JS 对象字面量解析单引号 `header` 与 `,{...}` URL 选项；
/// - 完整多段 `Rule ↔ <js>/@js:` 管线、无限制任意属性 `@attr`（含 `data-bid`）、纯 Swift XPath 求值器、`:regex` AllInOne 列表与 `###` 首匹配、方括号切片 `[-1:0]` 与 `!0:-1` 修复、`children` / `text.` / `%%`、递归 JSONPath `$..`、`@put/@get`、`ruleBookInfo.init`；
/// - 完整漫画多页 `nextContentUrl` + JS 解密 + 逐页 Referer Header，及 MangaDex / XKCD / 维基文库 / 古登堡内置公开 API 适配器。
final class BookSourceEngine {
    /// 严格对齐 Android Legado 桌面 Chrome UA（避免起点、笔趣阁等 PC 规则书源 302 跳移动版结构错位）
    static let defaultUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    private let tlsDelegate = LenientTLSDelegate()
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 13
        cfg.timeoutIntervalForResource = 22
        cfg.httpCookieStorage = HTTPCookieStorage.shared
        cfg.httpShouldSetCookies = true
        cfg.httpMaximumConnectionsPerHost = 8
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

    // MARK: - 通用 HTTP + WAF 检测 + 无头 WebView 自动兜底

    func fetchRawText(from urlString: String, headers: [String: String] = [:]) async throws -> (String, String) {
        let normalized = Self.normalizeUrl(urlString)
        guard let url = URL(string: normalized) else {
            throw NSError(domain: "BookSourceEngine", code: -1, userInfo: [NSLocalizedDescriptionKey: "无效的请求地址"])
        }
        var req = URLRequest(url: url)
        req.timeoutInterval = 13
        Self.applyDefaultBrowserHeaders(to: &req, customHeaders: headers)
        let (data, resp) = try await session.data(for: req)
        let finalUrl = resp.url?.absoluteString ?? normalized
        let text = Self.decodeText(data, response: resp)
        return (text, finalUrl)
    }

    static func applyDefaultBrowserHeaders(to req: inout URLRequest, customHeaders: [String: String]) {
        req.setValue(defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8", forHTTPHeaderField: "Accept")
        req.setValue("zh-CN,zh;q=0.9,en;q=0.8", forHTTPHeaderField: "Accept-Language")
        for (k, v) in customHeaders {
            if let safe = sanitizeHeaderValue(v) {
                req.setValue(safe, forHTTPHeaderField: k)
            }
        }
    }

    /// 检测 HTTP 状态码与响应体是否为 WAF / JS 探针（含起点 202 + `probe.js` / `var buid`、Cloudflare、401/403/429/503）
    static func detectWafOrVerification(statusCode: Int, body: String, headers: [AnyHashable: Any] = [:]) -> String? {
        let low = body.lowercased()
        let trimmedLen = body.trimmingCharacters(in: .whitespacesAndNewlines).count

        // 1. 起点 / 腾讯乐高 WAF 特征（HTTP 202 + 极短空 body + probe.js / var buid）
        if statusCode == 202 || low.contains("/probe.js") || low.contains("var buid") || low.contains("x-waf-captcha") {
            if trimmedLen < 2500 {
                return "站点触发了安全探针验证（HTTP \(statusCode)）"
            }
        }
        for (k, _) in headers {
            if "\(k)".lowercased().contains("x-waf-uuid") && trimmedLen < 2500 {
                return "站点触发了 WAF 防护校验"
            }
        }
        // 2. 常见拦截状态码
        if statusCode == 401 || statusCode == 403 || statusCode == 429 || statusCode == 503 {
            return "站点返回 HTTP \(statusCode) 访问受限，需网页验证或同步 Cookie"
        }
        // 3. Cloudflare / 人机验证 / JS 挑战页
        if trimmedLen < 12_000 {
            if low.contains("just a moment...") || low.contains("cf-browser-verification") || low.contains("challenge-platform") || low.contains("cf-challenge") {
                return "站点开启了 Cloudflare 人机验证"
            }
            if trimmedLen < 700 && low.contains("<body></body>") && low.contains("<script") {
                return "站点返回动态 JS 验证壳，需渲染执行"
            }
        }
        return nil
    }

    /// 完整执行带 Legado `,{"method":...,"charset":"gbk","body":...,"webView":true}` 选项的请求（支持单引号与 WAF 自动无头 WebView 兜底）
    func executeLegadoRequest(
        rawUrlRule: String,
        source: LegadoBookSource,
        key: String = "",
        page: Int = 1,
        vars: LegadoJSRuntime.VarBox? = nil,
        book: BookItem? = nil,
        isBulk: Bool = false
    ) async throws -> (body: String, finalUrl: String, statusCode: Int) {
        let sharedVars = vars ?? LegadoJSRuntime.VarBox()
        var working = rawUrlRule.trimmingCharacters(in: .whitespacesAndNewlines)

        // 1. 若 URL 规则含 @js: 或 <js>...</js>，先通过异步 JS 引擎求值
        if working.hasPrefix("@js:") || working.contains("<js>") {
            let script: String
            if working.hasPrefix("@js:") {
                script = String(working.dropFirst(4))
            } else {
                script = Self.extractEmbeddedJs(working).js ?? working
            }
            let outcome = await jsRuntime.evalAsync(
                script: script,
                result: working,
                baseUrl: source.bookSourceUrl,
                source: source,
                key: key,
                page: page,
                vars: sharedVars,
                book: book,
                isBulk: isBulk
            )
            if let ver = outcome.verificationRequired { throw ver }
            if let evaluated = outcome.value, !evaluated.isEmpty {
                working = evaluated
            }
        }

        // 支持 data: URI 直接返回内联数据
        if working.lowercased().hasPrefix("data:"), let comma = working.firstIndex(of: ",") {
            let meta = String(working[..<comma]).lowercased()
            let payload = String(working[working.index(after: comma)...])
            if meta.contains(";base64"), let d = Data(base64Encoded: payload, options: .ignoreUnknownCharacters) {
                return (String(decoding: d, as: UTF8.self), source.bookSourceUrl, 200)
            }
            return (payload.removingPercentEncoding ?? payload, source.bookSourceUrl, 200)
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
            vars: sharedVars,
            jsRuntime: jsRuntime
        )
        let targetUrl = Self.resolveUrl(base: source.bookSourceUrl, relative: filledUrl)

        var headers = Self.parseHeaderMap(source.header)
        if let extraH = optJson?["headers"] as? [String: Any] {
            for (k, v) in extraH { headers[k] = "\(v)" }
        }
        if headers["Referer"] == nil, let ref = Self.sanitizeHeaderValue(source.bookSourceUrl), ref.hasPrefix("http") {
            headers["Referer"] = ref
        }

        let useWebView: Bool = {
            if let b = optJson?["webView"] as? Bool { return b }
            if let s = optJson?["webView"] as? String { return s.lowercased() == "true" || !s.isEmpty }
            return false
        }()
        let webJs = optJson?["webJs"] as? String

        if useWebView && !isBulk {
            let webRes = try await HeadlessWebFetcher.shared.fetchRenderedHtml(
                urlString: targetUrl,
                headers: headers,
                customJs: webJs
            )
            return (webRes.html, webRes.finalUrl, 200)
        }

        let method = ((optJson?["method"] as? String) ?? "GET").uppercased()
        guard let url = URL(string: Self.normalizeUrl(targetUrl)) else {
            throw NSError(domain: "BookSourceEngine", code: -1, userInfo: [NSLocalizedDescriptionKey: "无效请求地址"])
        }
        var req = URLRequest(url: url)
        req.timeoutInterval = isBulk ? 8 : 13
        req.httpMethod = method == "POST" ? "POST" : "GET"
        Self.applyDefaultBrowserHeaders(to: &req, customHeaders: headers)

        if req.httpMethod == "POST" {
            let rawBody: String = {
                if let s = optJson?["body"] as? String { return s }
                if let obj = optJson?["body"], JSONSerialization.isValidJSONObject(obj),
                   let bd = try? JSONSerialization.data(withJSONObject: obj) {
                    return String(decoding: bd, as: UTF8.self)
                }
                return ""
            }()
            let isJsonBody = rawBody.trimmingCharacters(in: .whitespaces).hasPrefix("{") || rawBody.trimmingCharacters(in: .whitespaces).hasPrefix("[")
            let filledBody = Self.replaceTemplateVars(
                rawBody,
                key: isJsonBody ? key : encodedKey,
                rawKey: key,
                page: page,
                source: source,
                vars: sharedVars,
                jsRuntime: jsRuntime
            )
            if req.value(forHTTPHeaderField: "Content-Type") == nil {
                req.setValue(
                    isJsonBody
                        ? "application/json; charset=UTF-8"
                        : "application/x-www-form-urlencoded; charset=\(charset)",
                    forHTTPHeaderField: "Content-Type"
                )
            }
            req.httpBody = Self.encodeStringData(filledBody, charset: charset)
        }

        let (data, resp) = try await session.data(for: req)
        let http = resp as? HTTPURLResponse
        let status = http?.statusCode ?? 200
        let finalUrl = resp.url?.absoluteString ?? targetUrl
        let text = Self.decodeText(data, response: resp)

        // 2. 命中 WAF / HTTP 202 / 403 / 503 / probe.js 探针时，自动无头 WKWebView 渲染过盾并同步 Cookie！
        if let wafReason = Self.detectWafOrVerification(statusCode: status, body: text, headers: http?.allHeaderFields ?? [:]) {
            if !isBulk && req.httpMethod == "GET" {
                if let rendered = try? await HeadlessWebFetcher.shared.fetchRenderedHtml(
                    urlString: targetUrl,
                    headers: headers,
                    customJs: webJs,
                    waitSeconds: 2.2,
                    timeoutSeconds: 15.0
                ) {
                    if Self.detectWafOrVerification(statusCode: 200, body: rendered.html) == nil && rendered.html.count > 400 {
                        return (rendered.html, rendered.finalUrl, 200)
                    }
                }
                throw SourceVerificationRequiredError(
                    targetUrl: (source.loginUrl?.isEmpty == false) ? source.loginUrl! : targetUrl,
                    sourceName: source.bookSourceName,
                    statusCode: status,
                    reason: "\(wafReason)，请点击「网页验证」完成加载后重试"
                )
            }
        }

        return (text, finalUrl, status)
    }

    // MARK: - 发现分类解析（兼容 JSON 含 layout_flexBasisPercent / `名::URL` / `@js:` / `<js>` / 内置源）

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

        // 1. 支持 JSON 数组格式 [{"title": "...", "url": "...", "style": {"layout_flexBasisPercent": ...}}]
        if raw.hasPrefix("["),
           let normalizedJson = Self.normalizeJsonOrJsLiteral(raw),
           let data = normalizedJson.data(using: .utf8),
           let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] {
            return arr.compactMap { obj in
                let title = (obj["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let url = (obj["url"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let basis = ((obj["style"] as? [String: Any])?["layout_flexBasisPercent"] as? NSNumber)?.doubleValue ?? 0
                guard !title.isEmpty else { return nil }
                return ExploreCategory(title: title, url: url, basisPercent: basis, isHeader: url.isEmpty)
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
        if let adapter = source.builtinAdapter?.lowercased(), !adapter.isEmpty {
            return try await fetchBuiltinExplore(adapter: adapter, source: source, category: category, page: page)
        }
        let sharedVars = LegadoJSRuntime.VarBox()
        let (body, finalUrl, _) = try await executeLegadoRequest(
            rawUrlRule: category.url,
            source: source,
            key: "",
            page: page,
            vars: sharedVars
        )
        let rule = source.ruleExplore
        let fallbackSearch = source.ruleSearch
        let parsed = try await parseBookList(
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
            lastChapterRule: rule?.lastChapter ?? fallbackSearch?.lastChapter,
            wordCountRule: rule?.wordCount ?? fallbackSearch?.wordCount,
            vars: sharedVars
        )
        // 若常规拉取结果为空且页面疑为动态渲染 SPA，自动做一次无头 WebView 渲染重试
        if parsed.isEmpty && !body.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{") {
            let hdrs = Self.parseHeaderMap(source.header)
            if let webRes = try? await HeadlessWebFetcher.shared.fetchRenderedHtml(urlString: finalUrl, headers: hdrs, waitSeconds: 2.0, timeoutSeconds: 14.0),
               webRes.html.count > 400 {
                let retryParsed = try await parseBookList(
                    body: webRes.html,
                    baseUrl: webRes.finalUrl,
                    source: source,
                    category: category.title,
                    listRule: rule?.bookList ?? fallbackSearch?.bookList,
                    nameRule: rule?.name ?? fallbackSearch?.name,
                    authorRule: rule?.author ?? fallbackSearch?.author,
                    bookUrlRule: rule?.bookUrl ?? fallbackSearch?.bookUrl,
                    coverRule: rule?.coverUrl ?? fallbackSearch?.coverUrl,
                    introRule: rule?.intro ?? fallbackSearch?.intro,
                    kindRule: rule?.kind ?? fallbackSearch?.kind,
                    lastChapterRule: rule?.lastChapter ?? fallbackSearch?.lastChapter,
                    wordCountRule: rule?.wordCount ?? fallbackSearch?.wordCount,
                    vars: sharedVars
                )
                if !retryParsed.isEmpty { return retryParsed }
            }
        }
        return parsed
    }

    // MARK: - 单源搜索（含 302 搜索直达详情页自动识别）

    func searchSingleSource(_ source: LegadoBookSource, query: String, page: Int = 1, isBulk: Bool = false) async throws -> [BookItem] {
        if let adapter = source.builtinAdapter?.lowercased(), !adapter.isEmpty {
            return try await fetchBuiltinSearch(adapter: adapter, source: source, query: query, page: page)
        }
        guard let rawSearch = source.searchUrl?.trimmingCharacters(in: .whitespacesAndNewlines),
              !rawSearch.isEmpty else {
            return []
        }
        let sharedVars = LegadoJSRuntime.VarBox()
        let (body, finalUrl, _) = try await executeLegadoRequest(
            rawUrlRule: rawSearch,
            source: source,
            key: query,
            page: page,
            vars: sharedVars,
            isBulk: isBulk
        )
        let r = source.ruleSearch
        let list = try await parseBookList(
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
            lastChapterRule: r?.lastChapter,
            wordCountRule: r?.wordCount,
            vars: sharedVars,
            isBulk: isBulk
        )
        if !list.isEmpty { return list }

        // 302 搜索精确命中直达书籍详情页识别（很多笔趣阁站精准搜书名直接 302 跳到书页！）
        if let info = source.ruleBookInfo,
           let doc = try? SwiftSoup.parse(body, finalUrl),
           let detailName = evalElementRule(doc, rule: info.name, baseUrl: finalUrl, source: source, vars: sharedVars, isBulk: isBulk),
           !detailName.isEmpty,
           detailName.localizedCaseInsensitiveContains(query) || query.localizedCaseInsensitiveContains(detailName) {
            let author = evalElementRule(doc, rule: info.author, baseUrl: finalUrl, source: source, vars: sharedVars, isBulk: isBulk) ?? "未知作者"
            let cover = evalElementRule(doc, rule: info.coverUrl, baseUrl: finalUrl, source: source, vars: sharedVars, isBulk: isBulk)
            let intro = evalElementRule(doc, rule: info.intro, baseUrl: finalUrl, source: source, vars: sharedVars, isBulk: isBulk) ?? ""
            return [
                BookItem(
                    id: "\(source.bookSourceUrl):\(finalUrl):\(detailName)",
                    title: detailName,
                    author: author,
                    mediaType: source.mediaType,
                    status: "连载中",
                    catalogCode: Self.catalogCode(prefix: source.mediaType.codePrefix, seed: "\(detailName)|\(finalUrl)"),
                    category: "搜索",
                    description: intro,
                    coverUrl: (cover?.isEmpty == false) ? Self.resolveUrl(base: finalUrl, relative: cover!) : nil,
                    coverReferer: Self.sanitizeHeaderValue(source.bookSourceUrl),
                    sourceId: source.bookSourceUrl,
                    sourceName: source.bookSourceName,
                    bookUrl: finalUrl
                )
            ]
        }
        return []
    }

    // MARK: - 详情与完整多页目录抓取（支持 `ruleBookInfo.init` / `:regex` 捕获组 / 倒序 `-` / 启发式兜底）

    func fetchBookDetailAndToc(book: BookItem, source: LegadoBookSource) async throws -> (BookItem, [ChapterItem]) {
        if let adapter = source.builtinAdapter?.lowercased(), !adapter.isEmpty {
            return try await fetchBuiltinDetailAndToc(adapter: adapter, book: book, source: source)
        }
        let sharedVars = LegadoJSRuntime.VarBox()
        let (rawDetailBody, detailUrl, _) = try await executeLegadoRequest(
            rawUrlRule: book.bookUrl,
            source: source,
            vars: sharedVars,
            book: book
        )
        var detailBody = rawDetailBody
        var updated = book
        var tocTarget = book.tocUrl.isEmpty ? detailUrl : book.tocUrl

        // 执行 `ruleBookInfo.init` 预处理
        if let initRule = source.ruleBookInfo?.`init`?.trimmingCharacters(in: .whitespacesAndNewlines), !initRule.isEmpty {
            if let initOut = try await evalUnifiedPipeline(
                input: detailBody,
                rawRule: initRule,
                baseUrl: detailUrl,
                source: source,
                vars: sharedVars,
                book: book
            ), !initOut.isEmpty {
                detailBody = initOut
            }
        }

        let trimmedDetail = detailBody.trimmingCharacters(in: .whitespacesAndNewlines)
        if let info = source.ruleBookInfo {
            if (trimmedDetail.hasPrefix("{") || trimmedDetail.hasPrefix("[")),
               let data = trimmedDetail.data(using: .utf8),
               let jsonObj = try? JSONSerialization.jsonObject(with: data) {
                let name = evalJsonRule(jsonObj, rule: info.name, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated)
                if !name.isEmpty { updated.title = name }
                let intro = evalJsonRule(jsonObj, rule: info.intro, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated)
                if !intro.isEmpty { updated.description = intro }
                let author = evalJsonRule(jsonObj, rule: info.author, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated)
                if !author.isEmpty { updated.author = author }
                let cover = evalJsonRule(jsonObj, rule: info.coverUrl, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated)
                if !cover.isEmpty { updated.coverUrl = Self.resolveUrl(base: detailUrl, relative: cover) }
                let kind = evalJsonRule(jsonObj, rule: info.kind, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated)
                if !kind.isEmpty { updated.status = String(kind.prefix(24)) }
                let wc = evalJsonRule(jsonObj, rule: info.wordCount, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated)
                if !wc.isEmpty { updated.wordCount = wc }
                let lastC = evalJsonRule(jsonObj, rule: info.lastChapter, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated)
                if !lastC.isEmpty { updated.latestChapter = lastC }
                let toc = evalJsonRule(jsonObj, rule: info.tocUrl, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated)
                if !toc.isEmpty {
                    tocTarget = Self.resolveUrl(base: detailUrl, relative: toc)
                    updated.tocUrl = tocTarget
                }
            } else if let doc = try? SwiftSoup.parse(detailBody, detailUrl) {
                if let name = evalElementRule(doc, rule: info.name, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated), !name.isEmpty { updated.title = name }
                if let intro = evalElementRule(doc, rule: info.intro, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated), !intro.isEmpty { updated.description = intro }
                if let author = evalElementRule(doc, rule: info.author, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated), !author.isEmpty { updated.author = author }
                if let cover = evalElementRule(doc, rule: info.coverUrl, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated), !cover.isEmpty { updated.coverUrl = Self.resolveUrl(base: detailUrl, relative: cover) }
                if let kind = evalElementRule(doc, rule: info.kind, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated), !kind.isEmpty { updated.status = String(kind.prefix(24)) }
                if let wc = evalElementRule(doc, rule: info.wordCount, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated), !wc.isEmpty { updated.wordCount = wc }
                if let lastC = evalElementRule(doc, rule: info.lastChapter, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated), !lastC.isEmpty { updated.latestChapter = lastC }
                if let toc = evalElementRule(doc, rule: info.tocUrl, baseUrl: detailUrl, source: source, vars: sharedVars, book: updated), !toc.isEmpty {
                    tocTarget = Self.resolveUrl(base: detailUrl, relative: toc)
                    updated.tocUrl = tocTarget
                }
            }
        }

        // 多页目录连续拉取（最多 15 页）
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

                var tocBody: String
                let resolvedTocUrl: String
                if pageStep == 0, let cached = firstPageBody {
                    tocBody = cached
                    resolvedTocUrl = detailUrl
                    firstPageBody = nil
                } else {
                    guard let res = try? await executeLegadoRequest(rawUrlRule: currentTocUrl, source: source, vars: sharedVars, book: updated) else { break }
                    tocBody = res.body
                    resolvedTocUrl = res.finalUrl
                }

                // 执行 `ruleToc.preUpdateJs`（若有）
                if let preJs = tocRule.preUpdateJs?.trimmingCharacters(in: .whitespacesAndNewlines), !preJs.isEmpty {
                    let out = await jsRuntime.evalAsync(script: preJs, result: tocBody, baseUrl: resolvedTocUrl, source: source, vars: sharedVars, book: updated)
                    if let v = out.value, !v.isEmpty { tocBody = v }
                }

                // 支持前置 `<js>...</js>` 后接 CSS/JSONPath/Regex 选择器！
                let (effectiveTocBody, effectiveListRule) = try await runLeadingJsStages(
                    body: tocBody,
                    rule: cleanListRule,
                    baseUrl: resolvedTocUrl,
                    source: source,
                    vars: sharedVars,
                    book: updated
                )

                var nextUrlCandidate: String? = nil
                let trimmedToc = effectiveTocBody.trimmingCharacters(in: .whitespacesAndNewlines)

                // 分支 A：`:regex` AllInOne 捕获组目录（如起点中文 `:"sS":(\d)...`！）
                if effectiveListRule.hasPrefix(":") {
                    let pattern = String(effectiveListRule.dropFirst())
                    let groupMaps = Self.evalAllInOneRegex(text: effectiveTocBody, pattern: pattern)
                    for groups in groupMaps {
                        let title = Self.applyRegexTemplate(tocRule.chapterName ?? "$1", groups: groups)
                        let rawHref = Self.applyRegexTemplate(tocRule.chapterUrl ?? "$2", groups: groups)
                        let evalTitle = evalRegexPostJs(title, rawRule: tocRule.chapterName, baseUrl: resolvedTocUrl, source: source, vars: sharedVars, book: updated)
                        let evalHref = evalRegexPostJs(rawHref, rawRule: tocRule.chapterUrl, baseUrl: resolvedTocUrl, source: source, vars: sharedVars, book: updated)
                        let fullUrl = Self.resolveUrl(base: resolvedTocUrl, relative: evalHref)
                        if !evalTitle.isEmpty && !fullUrl.isEmpty {
                            chapters.append(ChapterItem(index: chapters.count, title: evalTitle, url: fullUrl))
                        }
                    }
                }
                // 分支 B：JSON 数组目录
                else if (trimmedToc.hasPrefix("{") || trimmedToc.hasPrefix("[")),
                        let data = trimmedToc.data(using: .utf8),
                        let jsonRoot = try? JSONSerialization.jsonObject(with: data) {
                    let list = evalJsonList(jsonRoot, path: effectiveListRule)
                    for item in list {
                        let title = evalJsonRule(item, rule: tocRule.chapterName, baseUrl: resolvedTocUrl, source: source, vars: sharedVars, book: updated)
                        let href = evalJsonRule(item, rule: tocRule.chapterUrl, baseUrl: resolvedTocUrl, source: source, vars: sharedVars, book: updated)
                        let fullUrl = Self.resolveUrl(base: resolvedTocUrl, relative: href)
                        if !title.isEmpty && !fullUrl.isEmpty {
                            chapters.append(ChapterItem(index: chapters.count, title: title, url: fullUrl))
                        }
                    }
                    if let nextRule = tocRule.nextTocUrl, !nextRule.isEmpty {
                        nextUrlCandidate = evalJsonRule(jsonRoot, rule: nextRule, baseUrl: resolvedTocUrl, source: source, vars: sharedVars, book: updated)
                    }
                }
                // 分支 C：HTML / CSS / XPath 目录
                else if let doc = try? SwiftSoup.parse(effectiveTocBody, resolvedTocUrl) {
                    let elements = selectElements(doc, rule: effectiveListRule)
                    for el in elements {
                        let title = evalElementRule(el, rule: tocRule.chapterName, baseUrl: resolvedTocUrl, source: source, vars: sharedVars, book: updated)
                            ?? (try? el.text())?.trimmingCharacters(in: .whitespacesAndNewlines)
                            ?? ""
                        let rawHref = evalElementRule(el, rule: tocRule.chapterUrl, baseUrl: resolvedTocUrl, source: source, vars: sharedVars, book: updated)
                            ?? (try? el.attr("href")) ?? ""
                        let fullUrl = Self.resolveUrl(base: resolvedTocUrl, relative: rawHref)
                        if !title.isEmpty && !fullUrl.isEmpty {
                            chapters.append(ChapterItem(index: chapters.count, title: title, url: fullUrl))
                        }
                    }
                    if let nextRule = tocRule.nextTocUrl, !nextRule.isEmpty {
                        nextUrlCandidate = evalElementRule(doc, rule: nextRule, baseUrl: resolvedTocUrl, source: source, vars: sharedVars, book: updated)
                    }
                }

                if let next = nextUrlCandidate?.trimmingCharacters(in: .whitespacesAndNewlines), !next.isEmpty {
                    currentTocUrl = Self.resolveUrl(base: resolvedTocUrl, relative: next)
                } else {
                    break
                }
            }
        }

        // 启发式目录兜底：若规则未提取出任何章节，尝试识别页面内的标准目录链接块
        if chapters.isEmpty, let doc = try? SwiftSoup.parse(detailBody, detailUrl) {
            let candidates = (try? doc.select("#list dd a, .listmain dd a, #chapterlist a, ul.chapter a, .chapter-list a").array()) ?? []
            for a in candidates {
                let title = ((try? a.text()) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let href = (try? a.attr("href")) ?? ""
                let full = Self.resolveUrl(base: detailUrl, relative: href)
                if !title.isEmpty && full.hasPrefix("http") {
                    chapters.append(ChapterItem(index: chapters.count, title: title, url: full))
                }
            }
        }

        if shouldReverse {
            chapters.reverse()
            chapters = chapters.enumerated().map { idx, ch in
                ChapterItem(index: idx, title: ch.title, url: ch.url, isVolume: ch.isVolume, isVip: ch.isVip, updateTime: ch.updateTime)
            }
        }
        updated.totalChapters = chapters.count
        if let last = chapters.last { updated.latestChapter = last.title }
        return (updated, chapters)
    }

    // MARK: - 章节正文 / 漫画图页抓取（完整支持多页合并 + JS 解密 + 逐页 Referer + 广告净化）

    func fetchChapterContent(chapter: ChapterItem, source: LegadoBookSource, book: BookItem? = nil) async throws -> (text: String, comicPages: [ComicPageItem]) {
        if let adapter = source.builtinAdapter?.lowercased(), !adapter.isEmpty {
            return try await fetchBuiltinChapterContent(adapter: adapter, chapter: chapter, source: source)
        }
        let contentRule = source.ruleContent?.content
        let nextRule = source.ruleContent?.nextContentUrl
        let replaceRegex = source.ruleContent?.replaceRegex
        let webJs = source.ruleContent?.webJs
        let sharedVars = LegadoJSRuntime.VarBox()

        var visitedUrls = Set<String>()
        var currentUrl = chapter.url
        var collectedTextParts: [String] = []
        var collectedPages: [ComicPageItem] = []
        var seenImageUrls = Set<String>()

        for _ in 0..<12 {
            let norm = Self.normalizeUrl(currentUrl)
            guard !norm.isEmpty, visitedUrls.insert(norm).inserted else { break }

            var (body, finalUrl, _) = try await executeLegadoRequest(
                rawUrlRule: currentUrl,
                source: source,
                vars: sharedVars,
                book: book
            )

            // 若配置了 `ruleContent.webJs`，用无头 WebView 渲染并跑 `webJs`
            if let wjs = webJs?.trimmingCharacters(in: .whitespacesAndNewlines), !wjs.isEmpty {
                let hdrs = Self.parseHeaderMap(source.header)
                if let webRes = try? await HeadlessWebFetcher.shared.fetchRenderedHtml(urlString: finalUrl, headers: hdrs, customJs: wjs) {
                    body = webRes.html
                    finalUrl = webRes.finalUrl
                }
            }

            let trimmed = body.trimmingCharacters(in: .whitespacesAndNewlines)
            var nextCandidate: String? = nil

            if source.mediaType == .comic {
                var extractedRawList: [String] = []
                if let r = contentRule?.trimmingCharacters(in: .whitespacesAndNewlines), !r.isEmpty {
                    let (effBody, effRule) = try await runLeadingJsStages(
                        body: body,
                        rule: r,
                        baseUrl: finalUrl,
                        source: source,
                        vars: sharedVars,
                        book: book,
                        chapter: chapter
                    )
                    let effTrim = effBody.trimmingCharacters(in: .whitespacesAndNewlines)
                    if effRule.isEmpty {
                        extractedRawList = Self.extractImageUrlsFromMixedString(effBody)
                    } else if (effTrim.hasPrefix("{") || effTrim.hasPrefix("[")),
                              let d = effTrim.data(using: .utf8),
                              let jObj = try? JSONSerialization.jsonObject(with: d) {
                        let rawStr = evalJsonRule(jObj, rule: effRule, baseUrl: finalUrl, source: source, vars: sharedVars, book: book, chapter: chapter)
                        extractedRawList = Self.extractImageUrlsFromMixedString(rawStr)
                        if let nr = nextRule, !nr.isEmpty {
                            nextCandidate = evalJsonRule(jObj, rule: nr, baseUrl: finalUrl, source: source, vars: sharedVars, book: book)
                        }
                    } else if let doc = try? SwiftSoup.parse(effBody, finalUrl) {
                        if let resStr = evalElementRule(doc, rule: effRule, baseUrl: finalUrl, source: source, keepLineBreaks: true, vars: sharedVars, book: book, chapter: chapter) {
                            extractedRawList = Self.extractImageUrlsFromMixedString(resStr)
                        }
                        if extractedRawList.isEmpty {
                            let matchedEls = selectElements(doc, rule: effRule)
                            for el in matchedEls {
                                for img in ((try? el.select("img").array()) ?? [el]) {
                                    let cand = ["data-original", "data-src", "data-lazy-src", "data-echo", "src"]
                                        .compactMap { try? img.attr($0) }
                                        .first { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !$0.hasPrefix("data:image") } ?? ""
                                    if !cand.isEmpty { extractedRawList.append(cand) }
                                }
                            }
                        }
                        if let nr = nextRule, !nr.isEmpty {
                            nextCandidate = evalElementRule(doc, rule: nr, baseUrl: finalUrl, source: source, vars: sharedVars, book: book)
                        }
                    }
                } else if let doc = try? SwiftSoup.parse(body, finalUrl) {
                    for img in (try? doc.select("img").array()) ?? [] {
                        let cand = ["data-original", "data-src", "data-lazy-src", "src"]
                            .compactMap { try? img.attr($0) }
                            .first { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !$0.hasPrefix("data:image") } ?? ""
                        if !cand.isEmpty { extractedRawList.append(cand) }
                    }
                }

                // 解析单图 URL 及可能附带的 Legado `,{"headers":{"Referer":"..."}}`
                for rawImg in extractedRawList {
                    let (urlOnly, opt) = Self.splitUrlAndOption(rawImg)
                    let resolved = Self.resolveUrl(base: finalUrl, relative: urlOnly)
                    guard resolved.hasPrefix("http"), seenImageUrls.insert(resolved).inserted else { continue }
                    var hdrs = Self.parseHeaderMap(source.header)
                    if let optH = opt?["headers"] as? [String: Any] {
                        for (k, v) in optH { hdrs[k] = "\(v)" }
                    }
                    if hdrs["Referer"] == nil, let ref = Self.sanitizeHeaderValue(finalUrl) {
                        hdrs["Referer"] = ref
                    }
                    collectedPages.append(ComicPageItem(index: collectedPages.count, url: resolved, headers: hdrs))
                }
            } else {
                var pageText = ""
                if let r = contentRule?.trimmingCharacters(in: .whitespacesAndNewlines), !r.isEmpty {
                    let (effBody, effRule) = try await runLeadingJsStages(
                        body: body,
                        rule: r,
                        baseUrl: finalUrl,
                        source: source,
                        vars: sharedVars,
                        book: book,
                        chapter: chapter
                    )
                    let effTrim = effBody.trimmingCharacters(in: .whitespacesAndNewlines)
                    if effRule.isEmpty {
                        pageText = Self.htmlToParagraphs(effBody)
                    } else if (effTrim.hasPrefix("{") || effTrim.hasPrefix("[")),
                              let d = effTrim.data(using: .utf8),
                              let jObj = try? JSONSerialization.jsonObject(with: d) {
                        pageText = Self.htmlToParagraphs(evalJsonRule(jObj, rule: effRule, baseUrl: finalUrl, source: source, vars: sharedVars, book: book, chapter: chapter))
                        if let nr = nextRule, !nr.isEmpty {
                            nextCandidate = evalJsonRule(jObj, rule: nr, baseUrl: finalUrl, source: source, vars: sharedVars, book: book)
                        }
                    } else if let doc = try? SwiftSoup.parse(effBody, finalUrl) {
                        if let extracted = evalElementRule(doc, rule: effRule, baseUrl: finalUrl, source: source, keepLineBreaks: true, vars: sharedVars, book: book, chapter: chapter),
                           !extracted.isEmpty {
                            pageText = extracted
                        }
                        if let nr = nextRule, !nr.isEmpty {
                            nextCandidate = evalElementRule(doc, rule: nr, baseUrl: finalUrl, source: source, vars: sharedVars, book: book)
                        }
                    }
                }
                if pageText.isEmpty, let doc = try? SwiftSoup.parse(body, finalUrl) {
                    if let fallback = try? doc.select("#content, .content, #chaptercontent, #BookText, .read-content, article").first()?.html() {
                        pageText = Self.htmlToParagraphs(fallback)
                    } else if !trimmed.hasPrefix("{") {
                        pageText = Self.htmlToParagraphs(body)
                    }
                }
                if !pageText.isEmpty { collectedTextParts.append(pageText) }
            }

            if let next = nextCandidate?.trimmingCharacters(in: .whitespacesAndNewlines),
               !next.isEmpty, next != currentUrl {
                let resolvedNext = Self.resolveUrl(base: finalUrl, relative: next)
                if resolvedNext != finalUrl && resolvedNext.hasPrefix("http") {
                    currentUrl = resolvedNext
                    continue
                }
            }
            break
        }

        if source.mediaType == .comic {
            return ("", collectedPages)
        }
        var merged = collectedTextParts.joined(separator: "\n\n")
        if let rep = replaceRegex, !rep.isEmpty {
            merged = Self.applyReplaceRegex(merged, rule: rep)
        }
        return (merged, [])
    }

    // MARK: - 单源分步调试器（1:1 复刻 Android SourceEditorScreen 4 步调试）

    func debugSource(_ source: LegadoBookSource, keyword: String) async -> [SourceDebugStep] {
        var steps: [SourceDebugStep] = []
        let kw = keyword.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? (source.ruleSearch?.checkKeyWord ?? (source.mediaType == .comic ? "海贼" : "诡秘"))
            : keyword

        // 第 1 步：搜索
        var firstBook: BookItem? = nil
        let t0 = Date()
        do {
            let results = try await searchSingleSource(source, query: kw)
            let ms = Int(Date().timeIntervalSince(t0) * 1000)
            firstBook = results.first
            steps.append(SourceDebugStep(
                stage: "1. 搜索「\(kw)」",
                success: !results.isEmpty,
                summary: results.isEmpty ? "返回 0 条（\(ms)ms）" : "命中 \(results.count) 本（\(ms)ms）",
                detail: results.prefix(3).map { "《\($0.title)》- \($0.author) | \($0.bookUrl)" }.joined(separator: "\n")
            ))
        } catch {
            steps.append(SourceDebugStep(stage: "1. 搜索「\(kw)」", success: false, summary: "搜索异常", detail: error.localizedDescription))
        }

        // 若搜索为空则尝试发现第 1 个分类
        if firstBook == nil, source.supportsExplore, let cat = parseExploreCategories(source).first(where: { !$0.isHeader && !$0.url.isEmpty }) {
            do {
                let exp = try await fetchExploreBooks(source: source, category: cat)
                firstBook = exp.first
                steps.append(SourceDebugStep(
                    stage: "1b. 发现「\(cat.title)」",
                    success: !exp.isEmpty,
                    summary: "拉取 \(exp.count) 本",
                    detail: exp.prefix(2).map { "《\($0.title)》| \($0.bookUrl)" }.joined(separator: "\n")
                ))
            } catch {
                steps.append(SourceDebugStep(stage: "1b. 发现「\(cat.title)」", success: false, summary: "发现异常", detail: error.localizedDescription))
            }
        }
        guard let targetBook = firstBook else { return steps }

        // 第 2-3 步：详情与目录
        var firstChapter: ChapterItem? = nil
        let t1 = Date()
        do {
            let (updated, chapters) = try await fetchBookDetailAndToc(book: targetBook, source: source)
            let ms = Int(Date().timeIntervalSince(t1) * 1000)
            firstChapter = chapters.first
            steps.append(SourceDebugStep(
                stage: "2. 书籍详情",
                success: true,
                summary: "《\(updated.title)》· \(updated.author)（\(ms)ms）",
                detail: "目录地址：\(updated.tocUrl.isEmpty ? updated.bookUrl : updated.tocUrl)\n简介：\(String(updated.description.prefix(90)))"
            ))
            steps.append(SourceDebugStep(
                stage: "3. 目录列表",
                success: !chapters.isEmpty,
                summary: chapters.isEmpty ? "目录为 0 章" : "解析到 \(chapters.count) 章",
                detail: chapters.prefix(3).map { "\($0.title) -> \($0.url)" }.joined(separator: "\n")
            ))
        } catch {
            steps.append(SourceDebugStep(stage: "2-3. 详情与目录", success: false, summary: "拉取失败", detail: error.localizedDescription))
            return steps
        }

        guard let ch = firstChapter else { return steps }

        // 第 4 步：首章正文/图页
        let t2 = Date()
        do {
            let (text, imgs) = try await fetchChapterContent(chapter: ch, source: source, book: targetBook)
            let ms = Int(Date().timeIntervalSince(t2) * 1000)
            if source.mediaType == .comic {
                steps.append(SourceDebugStep(
                    stage: "4. 漫画图页",
                    success: !imgs.isEmpty,
                    summary: "解析到 \(imgs.count) 张图页（\(ms)ms）",
                    detail: imgs.prefix(3).map(\.url).joined(separator: "\n")
                ))
            } else {
                steps.append(SourceDebugStep(
                    stage: "4. 章节正文",
                    success: text.count >= 20,
                    summary: "正文 \(text.count) 字（\(ms)ms）",
                    detail: String(text.prefix(160))
                ))
            }
        } catch {
            steps.append(SourceDebugStep(stage: "4. 正文拉取", success: false, summary: "拉取异常", detail: error.localizedDescription))
        }
        return steps
    }

    // MARK: - 书源单源深度校验（不误杀需登录/过盾好源）

    func checkSource(_ source: LegadoBookSource) async -> SourceCheckResult {
        let start = Date()
        let key = source.ruleSearch?.checkKeyWord?.trimmingCharacters(in: .whitespacesAndNewlines)
        var keywords: [String] = []
        if let k = key, !k.isEmpty { keywords.append(k) }
        if source.mediaType == .comic {
            keywords.append(contentsOf: ["海贼", "斗罗", "frieren"])
        } else {
            keywords.append(contentsOf: ["诡秘", "斗破", "修仙", "红楼梦"])
        }
        var seenK = Set<String>()
        keywords = keywords.filter { seenK.insert($0).inserted }

        var found: [BookItem] = []
        var lastError: String?
        var authTriggeredUrl: String? = nil

        for kw in keywords.prefix(3) {
            do {
                let res = try await searchSingleSource(source, query: kw, isBulk: false)
                if !res.isEmpty {
                    found = res
                    lastError = nil
                    break
                }
            } catch let ver as SourceVerificationRequiredError {
                authTriggeredUrl = ver.targetUrl
                lastError = ver.reason
                break
            } catch {
                lastError = error.localizedDescription
            }
        }

        if found.isEmpty && authTriggeredUrl == nil && source.supportsExplore {
            if let firstCat = parseExploreCategories(source).first(where: { !$0.isHeader && !$0.url.isEmpty }) {
                do {
                    let exp = try await fetchExploreBooks(source: source, category: firstCat)
                    if !exp.isEmpty {
                        found = exp
                        lastError = nil
                    }
                } catch let ver as SourceVerificationRequiredError {
                    authTriggeredUrl = ver.targetUrl
                    lastError = ver.reason
                } catch {
                    lastError = error.localizedDescription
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

        if let authU = authTriggeredUrl {
            return SourceCheckResult(
                sourceUrl: source.bookSourceUrl,
                state: .needsAuth,
                latencyMs: ms,
                message: "需网页验证或同步 Cookie",
                verifiedToc: false,
                authUrl: authU
            )
        }

        let probeUrl = (source.loginUrl?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false)
            ? source.loginUrl!
            : source.bookSourceUrl
        if let probed = try? await HeadlessWebFetcher.shared.fetchRenderedHtml(urlString: probeUrl, waitSeconds: 1.0, timeoutSeconds: 8.0),
           probed.html.count > 260 {
            return SourceCheckResult(
                sourceUrl: source.bookSourceUrl,
                state: .needsAuth,
                latencyMs: Int(Date().timeIntervalSince(start) * 1000),
                message: "网站可访问 · 请点网页验证",
                verifiedToc: false,
                authUrl: probeUrl
            )
        }

        return SourceCheckResult(
            sourceUrl: source.bookSourceUrl,
            state: .failed,
            latencyMs: ms,
            message: String((lastError ?? "未解析到有效书目").prefix(42)),
            verifiedToc: false
        )
    }

    // MARK: - 内置公开 API 适配器（MangaDex / XKCD / 中文维基文库 / 古登堡）

    private func fetchBuiltinExplore(adapter: String, source: LegadoBookSource, category: ExploreCategory, page: Int) async throws -> [BookItem] {
        switch adapter {
        case "mangadex":
            let offset = (page - 1) * 18
            let orderKey = category.url.isEmpty ? "followedCount" : category.url
            let urlStr = "https://api.mangadex.org/manga?limit=18&offset=\(offset)&includes[]=cover_art&includes[]=author&order[\(orderKey)]=desc&contentRating[]=safe&contentRating[]=suggestive"
            let (raw, _) = try await fetchRawText(from: urlStr)
            return parseMangaDexList(raw: raw, source: source, category: category.title)
        case "xkcd":
            let (raw, _) = try await fetchRawText(from: "https://xkcd.com/info.0.json")
            guard let d = raw.data(using: .utf8),
                  let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                  let latestNum = obj["num"] as? Int else { return [] }
            let nums = category.url == "classic" ? [327, 386, 538, 927, 936, 1357, 149, 303] : Array((max(1, latestNum - 7)...latestNum).reversed())
            return nums.map { n in
                BookItem(
                    id: "\(source.bookSourceUrl):\(n)",
                    title: "XKCD #\(n)",
                    author: "Randall Munroe",
                    mediaType: .comic,
                    status: "条漫",
                    catalogCode: Self.catalogCode(prefix: "CM", seed: "xkcd_\(n)"),
                    category: category.title,
                    description: "XKCD 经典科学与极客幽默条漫第 \(n) 期",
                    sourceId: source.bookSourceUrl,
                    sourceName: source.bookSourceName,
                    bookUrl: "https://xkcd.com/\(n)/info.0.json"
                )
            }
        case "wikisource":
            let kw = category.url.isEmpty ? "红楼梦" : category.url
            return try await fetchBuiltinSearch(adapter: "wikisource", source: source, query: kw, page: page)
        case "gutendex":
            let urlStr = category.url == "zh"
                ? "https://gutendex.com/books/?languages=zh&page=\(page)"
                : (category.url == "popular" ? "https://gutendex.com/books/?page=\(page)" : "https://gutendex.com/books/?topic=\(Self.percentEncode(category.url, charset: "UTF-8"))&page=\(page)")
            let (raw, _) = try await fetchRawText(from: urlStr)
            return parseGutendexList(raw: raw, source: source, category: category.title)
        default:
            return []
        }
    }

    private func fetchBuiltinSearch(adapter: String, source: LegadoBookSource, query: String, page: Int) async throws -> [BookItem] {
        let eq = Self.percentEncode(query, charset: "UTF-8")
        switch adapter {
        case "mangadex":
            let offset = (page - 1) * 18
            let urlStr = "https://api.mangadex.org/manga?title=\(eq)&limit=18&offset=\(offset)&includes[]=cover_art&includes[]=author&contentRating[]=safe&contentRating[]=suggestive"
            let (raw, _) = try await fetchRawText(from: urlStr)
            return parseMangaDexList(raw: raw, source: source, category: "搜索")
        case "wikisource":
            let urlStr = "https://zh.wikisource.org/w/api.php?action=query&list=search&srsearch=\(eq)&format=json&srlimit=18"
            let (raw, _) = try await fetchRawText(from: urlStr)
            guard let d = raw.data(using: .utf8),
                  let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                  let q = root["query"] as? [String: Any],
                  let list = q["search"] as? [[String: Any]] else { return [] }
            return list.compactMap { item in
                let title = (item["title"] as? String) ?? ""
                guard !title.isEmpty else { return nil }
                let snip = ((item["snippet"] as? String) ?? "").replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
                let encTitle = Self.percentEncode(title, charset: "UTF-8")
                return BookItem(
                    id: "\(source.bookSourceUrl):\(title)",
                    title: title,
                    author: "维基文库公版",
                    mediaType: .novel,
                    status: "公版典籍",
                    catalogCode: Self.catalogCode(prefix: "NV", seed: title),
                    category: "典籍",
                    description: snip,
                    sourceId: source.bookSourceUrl,
                    sourceName: source.bookSourceName,
                    bookUrl: "https://zh.wikisource.org/wiki/\(encTitle)"
                )
            }
        case "gutendex":
            let (raw, _) = try await fetchRawText(from: "https://gutendex.com/books/?search=\(eq)&page=\(page)")
            return parseGutendexList(raw: raw, source: source, category: "搜索")
        default:
            return []
        }
    }

    private func fetchBuiltinDetailAndToc(adapter: String, book: BookItem, source: LegadoBookSource) async throws -> (BookItem, [ChapterItem]) {
        switch adapter {
        case "mangadex":
            let mangaId = book.bookUrl.components(separatedBy: "/").last ?? book.bookUrl
            let feedUrl = "https://api.mangadex.org/manga/\(mangaId)/feed?limit=120&order[chapter]=asc&translatedLanguage[]=zh&translatedLanguage[]=zh-hk&translatedLanguage[]=en"
            let (raw, _) = try await fetchRawText(from: feedUrl)
            guard let d = raw.data(using: .utf8),
                  let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                  let list = root["data"] as? [[String: Any]] else { return (book, []) }
            let chapters: [ChapterItem] = list.enumerated().compactMap { idx, ch in
                let cid = (ch["id"] as? String) ?? ""
                guard !cid.isEmpty else { return nil }
                let attrs = (ch["attributes"] as? [String: Any]) ?? [:]
                let num = (attrs["chapter"] as? String) ?? "\(idx + 1)"
                let title = (attrs["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let lang = (attrs["translatedLanguage"] as? String) ?? ""
                let label = title.isEmpty ? "第 \(num) 话 [\(lang)]" : "第 \(num) 话 · \(title) [\(lang)]"
                return ChapterItem(index: idx, title: label, url: "https://api.mangadex.org/at-home/server/\(cid)")
            }
            var upd = book; upd.totalChapters = chapters.count
            return (upd, chapters)
        case "xkcd":
            return (book, [ChapterItem(index: 0, title: book.title, url: book.bookUrl)])
        case "wikisource":
            let title = book.title
            let enc = Self.percentEncode(title, charset: "UTF-8")
            let (raw, _) = try await fetchRawText(from: "https://zh.wikisource.org/w/api.php?action=parse&page=\(enc)&prop=links&format=json")
            var chapters: [ChapterItem] = [ChapterItem(index: 0, title: "\(title)（全文/总序）", url: "wikisource://\(title)")]
            if let d = raw.data(using: .utf8),
               let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
               let parse = root["parse"] as? [String: Any],
               let links = parse["links"] as? [[String: Any]] {
                for l in links {
                    if let target = l["*"] as? String, target.hasPrefix("\(title)/") {
                        let subName = String(target.dropFirst(title.count + 1))
                        chapters.append(ChapterItem(index: chapters.count, title: subName, url: "wikisource://\(target)"))
                        if chapters.count >= 200 { break }
                    }
                }
            }
            var upd = book; upd.totalChapters = chapters.count
            return (upd, chapters)
        case "gutendex":
            return (book, [ChapterItem(index: 0, title: "全本阅读", url: book.bookUrl)])
        default:
            return (book, [])
        }
    }

    private func fetchBuiltinChapterContent(adapter: String, chapter: ChapterItem, source: LegadoBookSource) async throws -> (text: String, comicPages: [ComicPageItem]) {
        switch adapter {
        case "mangadex":
            let (raw, _) = try await fetchRawText(from: chapter.url)
            guard let d = raw.data(using: .utf8),
                  let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                  let baseUrl = root["baseUrl"] as? String,
                  let ch = root["chapter"] as? [String: Any],
                  let hash = ch["hash"] as? String else { return ("", []) }
            let files = (ch["dataSaver"] as? [String]) ?? (ch["data"] as? [String]) ?? []
            let mode = (ch["dataSaver"] != nil) ? "data-saver" : "data"
            let pages = files.enumerated().map { idx, f in
                ComicPageItem(index: idx, url: "\(baseUrl)/\(mode)/\(hash)/\(f)", headers: ["Referer": "https://mangadex.org/"])
            }
            return ("", pages)
        case "xkcd":
            let (raw, _) = try await fetchRawText(from: chapter.url)
            guard let d = raw.data(using: .utf8),
                  let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                  let img = obj["img"] as? String else { return ("", []) }
            return ("", [ComicPageItem(index: 0, url: img)])
        case "wikisource":
            let pageTitle = chapter.url.replacingOccurrences(of: "wikisource://", with: "")
            let enc = Self.percentEncode(pageTitle, charset: "UTF-8")
            let (raw, _) = try await fetchRawText(from: "https://zh.wikisource.org/w/api.php?action=parse&page=\(enc)&prop=text&format=json")
            guard let d = raw.data(using: .utf8),
                  let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                  let parse = root["parse"] as? [String: Any],
                  let textObj = parse["text"] as? [String: Any],
                  let html = textObj["*"] as? String else { return ("", []) }
            return (Self.htmlToParagraphs(html), [])
        case "gutendex":
            let (raw, _) = try await fetchRawText(from: chapter.url)
            return (Self.htmlToParagraphs(raw), [])
        default:
            return ("", [])
        }
    }

    private func parseMangaDexList(raw: String, source: LegadoBookSource, category: String) -> [BookItem] {
        guard let d = raw.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let list = root["data"] as? [[String: Any]] else { return [] }
        return list.compactMap { m in
            let id = (m["id"] as? String) ?? ""
            guard !id.isEmpty, let attrs = m["attributes"] as? [String: Any] else { return nil }
            let titles = (attrs["title"] as? [String: Any]) ?? [:]
            let title = (titles["zh"] as? String) ?? (titles["zh-hk"] as? String) ?? (titles["en"] as? String) ?? (titles.values.first as? String) ?? ""
            guard !title.isEmpty else { return nil }
            let descs = (attrs["description"] as? [String: Any]) ?? [:]
            let intro = (descs["zh"] as? String) ?? (descs["en"] as? String) ?? ""
            var coverFile: String? = nil
            var author = "MangaDex"
            for rel in (m["relationships"] as? [[String: Any]]) ?? [] {
                let rt = (rel["type"] as? String) ?? ""
                let ra = (rel["attributes"] as? [String: Any]) ?? [:]
                if rt == "cover_art", let fn = ra["fileName"] as? String { coverFile = fn }
                if rt == "author", let n = ra["name"] as? String { author = n }
            }
            let coverUrl = coverFile.map { "https://uploads.mangadex.org/covers/\(id)/\($0).256.jpg" }
            return BookItem(
                id: "\(source.bookSourceUrl):\(id)",
                title: title,
                author: author,
                mediaType: .comic,
                status: (attrs["status"] as? String) ?? "连载中",
                catalogCode: Self.catalogCode(prefix: "CM", seed: id),
                category: category,
                description: intro,
                coverUrl: coverUrl,
                coverReferer: "https://mangadex.org/",
                sourceId: source.bookSourceUrl,
                sourceName: source.bookSourceName,
                bookUrl: "https://api.mangadex.org/manga/\(id)"
            )
        }
    }

    private func parseGutendexList(raw: String, source: LegadoBookSource, category: String) -> [BookItem] {
        guard let d = raw.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let list = root["results"] as? [[String: Any]] else { return [] }
        return list.compactMap { b in
            let title = (b["title"] as? String) ?? ""
            let formats = (b["formats"] as? [String: String]) ?? [:]
            guard !title.isEmpty,
                  let textUrl = formats["text/plain; charset=utf-8"] ?? formats["text/html"] ?? formats.values.first(where: { $0.contains(".txt") || $0.contains(".htm") }) else { return nil }
            let author = ((b["authors"] as? [[String: Any]])?.first?["name"] as? String) ?? "公版名家"
            let cover = formats["image/jpeg"]
            return BookItem(
                id: "\(source.bookSourceUrl):\(b["id"] ?? title)",
                title: title,
                author: author,
                mediaType: .novel,
                status: "已完结",
                catalogCode: Self.catalogCode(prefix: "NV", seed: title),
                category: category,
                description: "Project Gutenberg 经典公版藏书",
                coverUrl: cover,
                sourceId: source.bookSourceUrl,
                sourceName: source.bookSourceName,
                bookUrl: textUrl
            )
        }
    }

    // MARK: - 列表解析（支持多段 `<js>` + `:regex` AllInOne + JSONPath + CSS + XPath）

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
        lastChapterRule: String?,
        wordCountRule: String? = nil,
        vars: LegadoJSRuntime.VarBox? = nil,
        isBulk: Bool = false
    ) async throws -> [BookItem] {
        guard let listRule = listRule?.trimmingCharacters(in: .whitespacesAndNewlines), !listRule.isEmpty else {
            return []
        }
        let sharedVars = vars ?? LegadoJSRuntime.VarBox()

        // 1. 先执行列表规则前导 `<js>...</js>` 阶段，完整保留 `</js>` 之后的真实选择器！
        let (workingBody, effectiveListRule) = try await runLeadingJsStages(
            body: body,
            rule: listRule,
            baseUrl: baseUrl,
            source: source,
            vars: sharedVars,
            isBulk: isBulk
        )

        let trimmedBody = workingBody.trimmingCharacters(in: .whitespacesAndNewlines)

        // 2. `:regex` AllInOne 捕获组列表
        if effectiveListRule.hasPrefix(":") {
            let pattern = String(effectiveListRule.dropFirst())
            let matches = Self.evalAllInOneRegex(text: workingBody, pattern: pattern)
            return matches.compactMap { groups in
                let title = Self.applyRegexTemplate(nameRule ?? "$1", groups: groups).trimmingCharacters(in: .whitespacesAndNewlines)
                let rawUrl = Self.applyRegexTemplate(bookUrlRule ?? "$2", groups: groups)
                guard !title.isEmpty else { return nil }
                let fullUrl = Self.resolveUrl(base: baseUrl, relative: rawUrl.isEmpty ? baseUrl : rawUrl)
                let author = Self.applyRegexTemplate(authorRule ?? "", groups: groups)
                let cover = Self.applyRegexTemplate(coverRule ?? "", groups: groups)
                return BookItem(
                    id: "\(source.bookSourceUrl):\(fullUrl):\(title)",
                    title: title,
                    author: author.isEmpty ? "未知作者" : author,
                    mediaType: source.mediaType,
                    status: "连载中",
                    catalogCode: Self.catalogCode(prefix: source.mediaType.codePrefix, seed: "\(title)|\(fullUrl)"),
                    category: category,
                    description: Self.applyRegexTemplate(introRule ?? "", groups: groups),
                    coverUrl: cover.isEmpty ? nil : Self.resolveUrl(base: baseUrl, relative: cover),
                    coverReferer: Self.sanitizeHeaderValue(source.bookSourceUrl),
                    sourceId: source.bookSourceUrl,
                    sourceName: source.bookSourceName,
                    bookUrl: fullUrl,
                    latestChapter: Self.applyRegexTemplate(lastChapterRule ?? "", groups: groups)
                )
            }
        }

        // 3. JSON 响应解析（完整 JSONPath + 模板插值 + @js:）
        if (trimmedBody.hasPrefix("{") || trimmedBody.hasPrefix("[")),
           let data = trimmedBody.data(using: .utf8),
           let root = try? JSONSerialization.jsonObject(with: data) {
            let items = evalJsonList(root, path: effectiveListRule.isEmpty ? "$" : effectiveListRule)
            return items.compactMap { obj -> BookItem? in
                let title = evalJsonRule(obj, rule: nameRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk)
                let rawUrl = evalJsonRule(obj, rule: bookUrlRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk)
                guard !title.isEmpty else { return nil }
                let fullBookUrl = Self.resolveUrl(base: baseUrl, relative: rawUrl.isEmpty ? baseUrl : rawUrl)
                let author = evalJsonRule(obj, rule: authorRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk)
                let cover = evalJsonRule(obj, rule: coverRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk)
                let kind = evalJsonRule(obj, rule: kindRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk)
                return BookItem(
                    id: "\(source.bookSourceUrl):\(fullBookUrl):\(title)",
                    title: title,
                    author: author.isEmpty ? "未知作者" : author,
                    mediaType: source.mediaType,
                    status: kind.isEmpty ? "连载中" : String(kind.prefix(20)),
                    catalogCode: Self.catalogCode(prefix: source.mediaType.codePrefix, seed: "\(title)|\(fullBookUrl)"),
                    category: category,
                    description: evalJsonRule(obj, rule: introRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk),
                    coverUrl: cover.isEmpty ? nil : Self.resolveUrl(base: baseUrl, relative: cover),
                    coverReferer: Self.sanitizeHeaderValue(source.bookSourceUrl),
                    sourceId: source.bookSourceUrl,
                    sourceName: source.bookSourceName,
                    bookUrl: fullBookUrl,
                    latestChapter: evalJsonRule(obj, rule: lastChapterRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk),
                    wordCount: evalJsonRule(obj, rule: wordCountRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk)
                )
            }
        }

        // 4. HTML / CSS / XPath 规则解析
        guard !effectiveListRule.isEmpty, let doc = try? SwiftSoup.parse(workingBody, baseUrl) else { return [] }
        let elements = selectElements(doc, rule: effectiveListRule)
        var out: [BookItem] = []
        var seen = Set<String>()
        for el in elements {
            let title = (evalElementRule(el, rule: nameRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let rawHref = evalElementRule(el, rule: bookUrlRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk)
                ?? (try? el.select("a").first()?.attr("href")) ?? ""
            let fullUrl = Self.resolveUrl(base: baseUrl, relative: rawHref)
            guard !title.isEmpty, !fullUrl.isEmpty, seen.insert("\(title)|\(fullUrl)").inserted else { continue }
            let author = (evalElementRule(el, rule: authorRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let coverRaw = evalElementRule(el, rule: coverRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk)
            let coverUrl = (coverRaw ?? "").isEmpty ? nil : Self.resolveUrl(base: baseUrl, relative: coverRaw!)
            let kind = evalElementRule(el, rule: kindRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk) ?? "连载中"
            out.append(
                BookItem(
                    id: "\(source.bookSourceUrl):\(fullUrl):\(title)",
                    title: title,
                    author: author.isEmpty ? "未知作者" : author,
                    mediaType: source.mediaType,
                    status: String(kind.prefix(20)),
                    catalogCode: Self.catalogCode(prefix: source.mediaType.codePrefix, seed: "\(title)|\(fullUrl)"),
                    category: category,
                    description: evalElementRule(el, rule: introRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk) ?? "",
                    coverUrl: coverUrl,
                    coverReferer: Self.sanitizeHeaderValue(source.bookSourceUrl),
                    sourceId: source.bookSourceUrl,
                    sourceName: source.bookSourceName,
                    bookUrl: fullUrl,
                    latestChapter: evalElementRule(el, rule: lastChapterRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk) ?? "",
                    wordCount: evalElementRule(el, rule: wordCountRule, baseUrl: baseUrl, source: source, vars: sharedVars, isBulk: isBulk) ?? ""
                )
            )
        }
        return out
    }

    // MARK: - 多段 `Rule ↔ <js>/@js:` 管线拆分与执行（绝不丢弃 `</js>` 之后的选择器！）

    enum RuleStage {
        case rule(String)
        case js(String)
    }

    static func splitRuleStages(_ raw: String) -> [RuleStage] {
        var stages: [RuleStage] = []
        var cursor = raw.startIndex
        let end = raw.endIndex

        while cursor < end {
            let sub = raw[cursor..<end]
            let jsTagStart = sub.range(of: "<js>", options: .caseInsensitive)
            let atJsStart = sub.range(of: "@js:", options: .caseInsensitive)

            let nextKind: Int // 0=none, 1=<js>, 2=@js:
            let nextRange: Range<String.Index>?
            if let r1 = jsTagStart, let r2 = atJsStart {
                if r1.lowerBound <= r2.lowerBound { nextKind = 1; nextRange = r1 }
                else { nextKind = 2; nextRange = r2 }
            } else if let r1 = jsTagStart { nextKind = 1; nextRange = r1 }
            else if let r2 = atJsStart { nextKind = 2; nextRange = r2 }
            else { nextKind = 0; nextRange = nil }

            guard let nr = nextRange else {
                let rem = String(sub).trimmingCharacters(in: .whitespacesAndNewlines)
                if !rem.isEmpty { stages.append(.rule(rem)) }
                break
            }

            let before = String(raw[cursor..<nr.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
            if !before.isEmpty { stages.append(.rule(before)) }

            if nextKind == 1 {
                if let close = raw.range(of: "</js>", options: .caseInsensitive, range: nr.upperBound..<end) {
                    let code = String(raw[nr.upperBound..<close.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
                    if !code.isEmpty { stages.append(.js(code)) }
                    cursor = close.upperBound
                } else {
                    let code = String(raw[nr.upperBound..<end]).trimmingCharacters(in: .whitespacesAndNewlines)
                    if !code.isEmpty { stages.append(.js(code)) }
                    break
                }
            } else {
                let code = String(raw[nr.upperBound..<end]).trimmingCharacters(in: .whitespacesAndNewlines)
                if !code.isEmpty { stages.append(.js(code)) }
                break
            }
        }
        return stages
    }

    private func runLeadingJsStages(
        body: String,
        rule: String,
        baseUrl: String,
        source: LegadoBookSource,
        vars: LegadoJSRuntime.VarBox,
        book: BookItem? = nil,
        chapter: ChapterItem? = nil,
        isBulk: Bool = false
    ) async throws -> (body: String, remainingRule: String) {
        let stages = Self.splitRuleStages(rule)
        var curBody = body
        var idx = 0
        while idx < stages.count {
            if case .js(let code) = stages[idx] {
                let outcome = await jsRuntime.evalAsync(
                    script: code,
                    result: curBody,
                    baseUrl: baseUrl,
                    source: source,
                    src: curBody,
                    vars: vars,
                    book: book,
                    chapter: chapter,
                    isBulk: isBulk,
                    ruleStringEvaluator: { [weak self] content, r in
                        self?.evalInlineRuleSync(content: content, rule: r, baseUrl: baseUrl, source: source, vars: vars) ?? ""
                    },
                    ruleListEvaluator: { [weak self] content, r in
                        self?.evalInlineRuleListSync(content: content, rule: r, baseUrl: baseUrl, source: source) ?? []
                    },
                    ruleElementsEvaluator: { [weak self] content, r in
                        guard let doc = try? SwiftSoup.parse(content, baseUrl) else { return [] }
                        return self?.selectElements(doc, rule: r) ?? []
                    }
                )
                if let ver = outcome.verificationRequired { throw ver }
                if let v = outcome.value { curBody = v }
                idx += 1
            } else {
                break
            }
        }
        let restRules = stages[idx...].compactMap { stage -> String? in
            if case .rule(let r) = stage { return r }
            return nil
        }.joined(separator: "\n")
        return (curBody, restRules)
    }

    private func evalUnifiedPipeline(
        input: String,
        rawRule: String,
        baseUrl: String,
        source: LegadoBookSource,
        vars: LegadoJSRuntime.VarBox,
        book: BookItem? = nil
    ) async throws -> String? {
        let stages = Self.splitRuleStages(rawRule)
        var cur = input
        for stage in stages {
            switch stage {
            case .js(let code):
                let outcome = await jsRuntime.evalAsync(
                    script: code,
                    result: cur,
                    baseUrl: baseUrl,
                    source: source,
                    src: cur,
                    vars: vars,
                    book: book
                )
                if let ver = outcome.verificationRequired { throw ver }
                if let v = outcome.value { cur = v }
            case .rule(let r):
                cur = evalInlineRuleSync(content: cur, rule: r, baseUrl: baseUrl, source: source, vars: vars)
            }
        }
        return cur
    }

    private func evalInlineRuleSync(content: String, rule: String, baseUrl: String, source: LegadoBookSource, vars: LegadoJSRuntime.VarBox) -> String {
        let trimmed = content.trimmingCharacters(in: .whitespacesAndNewlines)
        if (trimmed.hasPrefix("{") || trimmed.hasPrefix("[")),
           let d = trimmed.data(using: .utf8),
           let jObj = try? JSONSerialization.jsonObject(with: d) {
            return evalJsonRule(jObj, rule: rule, baseUrl: baseUrl, source: source, vars: vars)
        }
        if let doc = try? SwiftSoup.parse(content, baseUrl) {
            return evalElementRule(doc, rule: rule, baseUrl: baseUrl, source: source, vars: vars) ?? ""
        }
        return ""
    }

    private func evalInlineRuleListSync(content: String, rule: String, baseUrl: String, source: LegadoBookSource) -> [String] {
        let trimmed = content.trimmingCharacters(in: .whitespacesAndNewlines)
        if (trimmed.hasPrefix("{") || trimmed.hasPrefix("[")),
           let d = trimmed.data(using: .utf8),
           let jObj = try? JSONSerialization.jsonObject(with: d) {
            return evalJsonList(jObj, path: rule).map { "\($0)" }
        }
        if let doc = try? SwiftSoup.parse(content, baseUrl) {
            return selectElements(doc, rule: rule).compactMap { try? $0.outerHtml() }
        }
        return []
    }

    // MARK: - 满血元素选择器（支持 XPath / || / && / %% / [a:b] / [-1:0] / !0:-1 修复 / children / text. / 多类名）

    func selectElements(_ root: Element, rule: String) -> [Element] {
        let cleanRule = Self.splitRuleStages(rule).compactMap { if case .rule(let r) = $0 { return r }; return nil }.joined()
        let candidates = Self.splitTopLevel(cleanRule, by: "||")
        for cand in candidates where !cand.isEmpty {
            let percentParts = Self.splitTopLevel(cand, by: "%%")
            if percentParts.count > 1 {
                let lists = percentParts.map { selectElementsAndGroup(root, expr: $0) }
                let maxCount = lists.map(\.count).max() ?? 0
                var interleaved: [Element] = []
                for i in 0..<maxCount {
                    for l in lists where i < l.count { interleaved.append(l[i]) }
                }
                if !interleaved.isEmpty { return interleaved }
                continue
            }
            let combined = selectElementsAndGroup(root, expr: cand)
            if !combined.isEmpty { return combined }
        }
        return []
    }

    private func selectElementsAndGroup(_ root: Element, expr: String) -> [Element] {
        let andParts = Self.splitTopLevel(expr, by: "&&")
        var combined: [Element] = []
        for part in andParts where !part.isEmpty {
            let trimmed = part.trimmingCharacters(in: .whitespacesAndNewlines)
            if Self.isXPathExpression(trimmed) {
                combined.append(contentsOf: Self.evalXPathElements(root, xpath: trimmed))
            } else {
                combined.append(contentsOf: selectElementsChain(root, chain: trimmed))
            }
        }
        return combined
    }

    private func selectElementsChain(_ root: Element, chain: String) -> [Element] {
        let steps = Self.splitTopLevel(chain, by: "@")
        var current: [Element] = [root]
        for step in steps where !step.isEmpty {
            var next: [Element] = []
            if step == "children" {
                for el in current { next.append(contentsOf: el.children().array()) }
                current = next
                if current.isEmpty { break }
                continue
            }
            if step.hasPrefix("text.") {
                let needle = String(step.dropFirst(5))
                for el in current {
                    if let matched = try? el.select(":containsOwn(\(needle))").array() {
                        next.append(contentsOf: matched)
                    }
                }
                current = next
                if current.isEmpty { break }
                continue
            }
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

    func evalElementRule(
        _ root: Element,
        rule: String?,
        baseUrl: String,
        source: LegadoBookSource,
        keepLineBreaks: Bool = false,
        vars: LegadoJSRuntime.VarBox? = nil,
        book: BookItem? = nil,
        chapter: ChapterItem? = nil,
        isBulk: Bool = false
    ) -> String? {
        guard var rawRule = rule?.trimmingCharacters(in: .whitespacesAndNewlines), !rawRule.isEmpty else { return nil }
        let sharedVars = vars ?? LegadoJSRuntime.VarBox()

        // 1. 解析并剥离 `@put:{key:rule}`，实时写入 sharedVars
        rawRule = processPutDirectives(rawRule, root: root, baseUrl: baseUrl, source: source, vars: sharedVars)
        // 2. 替换 `@get:{key}`
        rawRule = Self.replaceGetDirectives(rawRule, vars: sharedVars)
        guard !rawRule.isEmpty else { return nil }

        let stages = Self.splitRuleStages(rawRule)
        var currentValue: String? = nil

        for stage in stages {
            switch stage {
            case .rule(let coreExpression):
                if coreExpression.contains("{{") && coreExpression.contains("}}") && !coreExpression.hasPrefix("@") {
                    currentValue = Self.interpolateElementTemplate(coreExpression, root: root, baseUrl: baseUrl, source: source, engine: self, vars: sharedVars)
                } else {
                    for alt in Self.splitTopLevel(coreExpression, by: "||") {
                        let cleanAlt = alt.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !cleanAlt.isEmpty else { continue }
                        let andSegments = Self.splitTopLevel(cleanAlt, by: "&&")
                        var joined: [String] = []
                        for seg in andSegments where !seg.isEmpty {
                            if let val = evalSingleElementRule(root, rule: seg, keepLineBreaks: keepLineBreaks), !val.isEmpty {
                                joined.append(val)
                            }
                        }
                        if !joined.isEmpty {
                            currentValue = joined.joined(separator: keepLineBreaks ? "\n\n" : "\n")
                            break
                        }
                    }
                }
            case .js(let jsCode):
                let inputForJs = currentValue ?? ((try? root.outerHtml()) ?? "")
                let outcome = jsRuntime.evalSyncWithOutcome(
                    script: jsCode,
                    result: inputForJs,
                    baseUrl: baseUrl,
                    source: source,
                    src: (try? root.outerHtml()) ?? "",
                    vars: sharedVars,
                    book: book,
                    chapter: chapter,
                    isBulk: isBulk,
                    ruleStringEvaluator: { [weak self] _, subRule in
                        self?.evalElementRule(root, rule: subRule, baseUrl: baseUrl, source: source, keepLineBreaks: keepLineBreaks, vars: sharedVars, book: book, chapter: chapter, isBulk: isBulk) ?? ""
                    },
                    ruleListEvaluator: { [weak self] _, subRule in
                        guard let self else { return [] }
                        return self.selectElements(root, rule: subRule).compactMap { try? $0.text() }
                    },
                    ruleElementsEvaluator: { [weak self] _, subRule in
                        self?.selectElements(root, rule: subRule) ?? []
                    }
                )
                if let out = outcome.value {
                    currentValue = out.trimmingCharacters(in: .whitespacesAndNewlines)
                }
            }
        }
        return currentValue?.isEmpty == true ? nil : currentValue
    }

    private func evalSingleElementRule(_ root: Element, rule: String, keepLineBreaks: Bool) -> String? {
        // 先按顶层 `##` 拆分正则替换（支持尾部 `###` 仅保留首个匹配语义！）
        let firstMatchOnly = rule.hasSuffix("###")
        let strippedTriple = firstMatchOnly ? String(rule.dropLast(3)) : rule
        let hashParts = Self.splitTopLevel(strippedTriple, by: "##")
        let coreRule = hashParts[0].trimmingCharacters(in: .whitespacesAndNewlines)
        let regexPattern = hashParts.count > 1 ? hashParts[1] : nil
        let replacement = hashParts.count > 2 ? hashParts[2] : ""

        var extracted: String

        // 纯 Swift XPath 直接求值（完美支持起点 `//meta[@property='og:novel:book_name']/@content` 等全部 XPath！）
        if Self.isXPathExpression(coreRule) {
            extracted = Self.evalXPathString(root, xpath: coreRule, keepLineBreaks: keepLineBreaks)
        } else {
            let steps = Self.splitTopLevel(coreRule, by: "@")
            var attr = "text"
            var selectorSteps = steps
            // 放开属性限制：凡尾部是合法属性名/关键字（含 data-bid、data-lazy、onclick、content 等）均识别为取属性！
            if let last = steps.last, Self.isAttributeToken(last) {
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
            guard !matchedElements.isEmpty else { return nil }

            // 聚合全部匹配节点（对齐 Android，不再因 `.first` 丢失多段正文/标签）
            var pieces: [String] = []
            for el in matchedElements {
                let piece: String
                switch attr {
                case "html", "all":
                    let rawH = (try? el.html()) ?? ""
                    piece = keepLineBreaks ? Self.htmlToParagraphs(rawH) : rawH
                case "ownText":
                    piece = el.ownText()
                case "text", "textNodes":
                    if keepLineBreaks {
                        piece = Self.htmlToParagraphs((try? el.html()) ?? (try? el.text()) ?? "")
                    } else {
                        piece = (try? el.text()) ?? ""
                    }
                default:
                    piece = (try? el.attr(attr)) ?? ""
                }
                let t = piece.trimmingCharacters(in: .whitespacesAndNewlines)
                if !t.isEmpty { pieces.append(t) }
                // 单值 URL 属性仅取首个非空，避免多个 href 拼成非法 URL
                if !pieces.isEmpty && (attr == "href" || attr == "src" || attr.hasPrefix("data-")) && !keepLineBreaks {
                    break
                }
            }
            extracted = pieces.joined(separator: keepLineBreaks ? "\n\n" : "\n")
        }

        if let pat = regexPattern, !pat.isEmpty,
           let regex = try? NSRegularExpression(pattern: pat, options: [.dotMatchesLineSeparators]) {
            let range = NSRange(extracted.startIndex..., in: extracted)
            if firstMatchOnly {
                if let m = regex.firstMatch(in: extracted, range: range) {
                    if replacement.isEmpty {
                        let r = Range(m.range, in: extracted)!
                        extracted = String(extracted[r])
                    } else {
                        extracted = regex.replacementString(for: m, in: extracted, offset: 0, template: replacement)
                    }
                } else {
                    extracted = ""
                }
            } else {
                extracted = regex.stringByReplacingMatches(in: extracted, range: range, withTemplate: replacement)
            }
        }
        let finalVal = extracted.trimmingCharacters(in: .whitespacesAndNewlines)
        return finalVal.isEmpty ? nil : finalVal
    }

    private static func isAttributeToken(_ token: String) -> Bool {
        let t = token.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !t.isEmpty else { return false }
        let keywords: Set<String> = ["text", "html", "textNodes", "ownText", "all", "href", "src", "title", "content", "alt", "value", "onclick", "style"]
        if keywords.contains(t) { return true }
        if t.hasPrefix("data-") || t.hasPrefix("v-") || t.hasPrefix("aria-") { return true }
        // 不含 CSS 特征符号（`.` `#` `[` `]` ` ` `>` `:` `+` `~`）且非纯 HTML 标签的标识符
        if t.contains(".") || t.contains("#") || t.contains("[") || t.contains(" ") || t.contains(">") || t.contains(":") { return false }
        let htmlTags: Set<String> = ["a", "p", "div", "span", "li", "ul", "ol", "dd", "dt", "dl", "h1", "h2", "h3", "h4", "h5", "h6", "img", "tr", "td", "th", "table", "tbody", "section", "article", "header", "footer", "nav", "meta", "script", "strong", "em", "b", "i", "em", "small", "font", "center", "body", "children"]
        if htmlTags.contains(t.lowercased()) { return false }
        return t.allSatisfy { $0.isLetter || $0.isNumber || $0 == "-" || $0 == "_" }
    }

    // MARK: - 纯 Swift XPath 求值器（基于 SwiftSoup，完美支持起点 `//meta[@property=...]/@content` 与 `following-sibling::`）

    static func isXPathExpression(_ raw: String) -> Bool {
        let s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return s.hasPrefix("//") || s.hasPrefix("./") || s.lowercased().hasPrefix("@xpath:")
    }

    static func evalXPathString(_ root: Element, xpath: String, keepLineBreaks: Bool = false) -> String {
        var clean = xpath.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.lowercased().hasPrefix("@xpath:") { clean = String(clean.dropFirst(7)).trimmingCharacters(in: .whitespaces) }

        var attrTarget: String? = nil
        var textTarget = false
        if clean.hasSuffix("/text()") {
            textTarget = true
            clean = String(clean.dropLast(7))
        } else if let atRange = clean.range(of: "/@", options: .backwards),
                  !clean[atRange.upperBound...].contains("]") && !clean[atRange.upperBound...].contains("/") {
            attrTarget = String(clean[atRange.upperBound...])
            clean = String(clean[..<atRange.lowerBound])
        }

        let nodes = evalXPathElements(root, xpath: clean)
        guard !nodes.isEmpty else { return "" }
        if let attr = attrTarget {
            return nodes.compactMap { try? $0.attr(attr) }.first(where: { !$0.isEmpty }) ?? ""
        }
        if textTarget {
            let texts = nodes.map { keepLineBreaks ? htmlToParagraphs((try? $0.html()) ?? "") : ((try? $0.text()) ?? "") }
                .filter { !$0.isEmpty }
            return texts.joined(separator: keepLineBreaks ? "\n\n" : "\n")
        }
        return nodes.map { keepLineBreaks ? htmlToParagraphs((try? $0.html()) ?? "") : ((try? $0.text()) ?? "") }
            .filter { !$0.isEmpty }
            .joined(separator: keepLineBreaks ? "\n\n" : "\n")
    }

    static func evalXPathElements(_ root: Element, xpath: String) -> [Element] {
        var clean = xpath.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.lowercased().hasPrefix("@xpath:") { clean = String(clean.dropFirst(7)).trimmingCharacters(in: .whitespaces) }
        if clean.hasSuffix("/text()") { clean = String(clean.dropLast(7)) }

        // 按顶层 `/` 和 `//` 切分路径步骤（忽略方括号与引号内的斜杠）
        var steps: [(recursive: Bool, raw: String)] = []
        var buf = ""
        var inSq = false
        var inDq = false
        var bracketDepth = 0
        var nextRecursive = false
        let chars = Array(clean)
        var i = 0
        while i < chars.count {
            let c = chars[i]
            if c == "'" && !inDq { inSq.toggle(); buf.append(c); i += 1 }
            else if c == "\"" && !inSq { inDq.toggle(); buf.append(c); i += 1 }
            else if !inSq && !inDq && c == "[" { bracketDepth += 1; buf.append(c); i += 1 }
            else if !inSq && !inDq && c == "]" { bracketDepth = max(0, bracketDepth - 1); buf.append(c); i += 1 }
            else if !inSq && !inDq && bracketDepth == 0 && c == "/" {
                let t = buf.trimmingCharacters(in: .whitespaces)
                if !t.isEmpty && t != "." { steps.append((nextRecursive, t)) }
                buf = ""
                if i + 1 < chars.count && chars[i + 1] == "/" {
                    nextRecursive = true
                    i += 2
                } else {
                    nextRecursive = false
                    i += 1
                }
            } else {
                buf.append(c)
                i += 1
            }
        }
        let tail = buf.trimmingCharacters(in: .whitespaces)
        if !tail.isEmpty && tail != "." { steps.append((nextRecursive, tail)) }

        var current: [Element] = [root]
        for step in steps {
            var next: [Element] = []
            var axis = step.recursive ? "descendant" : "child"
            var body = step.raw
            if body == ".." {
                for el in current { if let p = el.parent() { next.append(p) } }
                current = next
                continue
            }
            if let axisSep = body.range(of: "::") {
                axis = String(body[..<axisSep.lowerBound]).lowercased()
                body = String(body[axisSep.upperBound...])
            }
            // 提取标签名与全部 `[...]` 谓词
            let (tagName, predicates) = splitXPathTagAndPredicates(body)

            for el in current {
                var candidates: [Element] = []
                switch axis {
                case "following-sibling":
                    var sib = try? el.nextElementSibling()
                    while let s = sib {
                        if tagName == "*" || s.tagName().caseInsensitiveCompare(tagName) == .orderedSame { candidates.append(s) }
                        sib = try? s.nextElementSibling()
                    }
                case "preceding-sibling":
                    var sib = try? el.previousElementSibling()
                    while let s = sib {
                        if tagName == "*" || s.tagName().caseInsensitiveCompare(tagName) == .orderedSame { candidates.append(s) }
                        sib = try? s.previousElementSibling()
                    }
                case "parent":
                    if let p = el.parent(), (tagName == "*" || p.tagName().caseInsensitiveCompare(tagName) == .orderedSame) {
                        candidates.append(p)
                    }
                case "child":
                    for ch in el.children().array() {
                        if tagName == "*" || ch.tagName().caseInsensitiveCompare(tagName) == .orderedSame { candidates.append(ch) }
                    }
                default: // descendant
                    let css = tagName == "*" ? "*" : tagName
                    if let found = try? el.select(css).array() {
                        candidates.append(contentsOf: found)
                    }
                }
                for pred in predicates {
                    candidates = filterXPathByPredicate(candidates, predicate: pred)
                }
                next.append(contentsOf: candidates)
            }
            current = next
            if current.isEmpty { break }
        }
        return current
    }

    private static func splitXPathTagAndPredicates(_ raw: String) -> (String, [String]) {
        guard let firstBr = raw.firstIndex(of: "[") else {
            return (raw.isEmpty ? "*" : raw, [])
        }
        let tag = String(raw[..<firstBr]).trimmingCharacters(in: .whitespaces)
        var preds: [String] = []
        var depth = 0
        var startIdx: String.Index? = nil
        var idx = firstBr
        while idx < raw.endIndex {
            let c = raw[idx]
            if c == "[" {
                if depth == 0 { startIdx = raw.index(after: idx) }
                depth += 1
            } else if c == "]" {
                depth -= 1
                if depth == 0, let s = startIdx {
                    preds.append(String(raw[s..<idx]).trimmingCharacters(in: .whitespaces))
                    startIdx = nil
                }
            }
            idx = raw.index(after: idx)
        }
        return (tag.isEmpty ? "*" : tag, preds)
    }

    private static func filterXPathByPredicate(_ elements: [Element], predicate: String) -> [Element] {
        guard !elements.isEmpty else { return [] }
        let p = predicate.trimmingCharacters(in: .whitespaces)
        if p == "last()" { return [elements.last!] }
        if let n = Int(p) {
            // XPath 正索引从 1 开始；Legado 扩展支持负索引（-1 为末尾）
            let idx = n < 0 ? (elements.count + n) : (n - 1)
            return elements.indices.contains(idx) ? [elements[idx]] : []
        }
        return elements.enumerated().compactMap { offset, el in
            evalXPathCondition(el, position1Based: offset + 1, total: elements.count, cond: p) ? el : nil
        }
    }

    private static func evalXPathCondition(_ el: Element, position1Based: Int, total: Int, cond: String) -> Bool {
        let trimmed = cond.trimmingCharacters(in: .whitespaces)
        // 支持 `or`
        let orParts = trimmed.components(separatedBy: " or ")
        if orParts.count > 1 {
            return orParts.contains { evalXPathCondition(el, position1Based: position1Based, total: total, cond: $0) }
        }
        // 支持 `and`
        let andParts = trimmed.components(separatedBy: " and ")
        if andParts.count > 1 {
            return andParts.allSatisfy { evalXPathCondition(el, position1Based: position1Based, total: total, cond: $0) }
        }
        if trimmed.hasPrefix("not(") && trimmed.hasSuffix(")") {
            let inner = String(trimmed.dropFirst(4).dropLast(1))
            return !evalXPathCondition(el, position1Based: position1Based, total: total, cond: inner)
        }
        // contains(@attr, 'val') / contains(text(), 'val')
        if let reg = try? NSRegularExpression(pattern: #"^contains\(\s*([^,]+?)\s*,\s*['"]([^'"]*)['"]\s*\)$"#),
           let m = reg.firstMatch(in: trimmed, range: NSRange(trimmed.startIndex..., in: trimmed)),
           let r1 = Range(m.range(at: 1), in: trimmed),
           let r2 = Range(m.range(at: 2), in: trimmed) {
            let lhs = readXPathNodeValue(el, expr: String(trimmed[r1]))
            return lhs.contains(String(trimmed[r2]))
        }
        // @attr='val' 或 text()='val' 或 @attr!='val'
        if let reg = try? NSRegularExpression(pattern: #"^([^=!<>]+?)\s*(=|!=)\s*['"]([^'"]*)['"]$"#),
           let m = reg.firstMatch(in: trimmed, range: NSRange(trimmed.startIndex..., in: trimmed)),
           let r1 = Range(m.range(at: 1), in: trimmed),
           let r2 = Range(m.range(at: 2), in: trimmed),
           let r3 = Range(m.range(at: 3), in: trimmed) {
            let lhs = readXPathNodeValue(el, expr: String(trimmed[r1]))
            let op = String(trimmed[r2])
            let rhs = String(trimmed[r3])
            return op == "=" ? (lhs == rhs) : (lhs != rhs)
        }
        // 仅属性存在性 `[@data-bid]`
        if trimmed.hasPrefix("@") {
            let attr = String(trimmed.dropFirst())
            return !(((try? el.attr(attr)) ?? "").isEmpty)
        }
        return true
    }

    private static func readXPathNodeValue(_ el: Element, expr: String) -> String {
        let e = expr.trimmingCharacters(in: .whitespaces)
        if e == "text()" || e == "." || e == "string(.)" {
            return ((try? el.text()) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        }
        if e.hasPrefix("@") {
            return (try? el.attr(String(e.dropFirst()))) ?? ""
        }
        return ((try? el.select(e).first()?.text()) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // MARK: - 增强型 JSONPath（支持 `$..key` 递归下降 / `['key']` / `[0:5]` / `[-1]` / `[?(@.k==v)]` / `$.*` / `||` / `&&`）

    private func evalJsonList(_ root: Any, path: String) -> [Any] {
        let clean = path.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "@json:", with: "")
        for alt in Self.splitTopLevel(clean, by: "||") {
            let matched = evalJsonPathNodes(root, path: alt)
            if matched.count == 1, let innerArr = matched[0] as? [Any] {
                if !innerArr.isEmpty { return innerArr }
            } else if !matched.isEmpty {
                return matched
            }
        }
        return []
    }

    private func evalJsonPathNodes(_ root: Any, path rawPath: String) -> [Any] {
        let p = rawPath.trimmingCharacters(in: .whitespacesAndNewlines)
        if p.isEmpty || p == "$" || p == "$.*" || p == "$[*]" {
            if let arr = root as? [Any] { return arr }
            if let dict = root as? [String: Any] { return p == "$.*" ? Array(dict.values) : [root] }
            return [root]
        }

        // 支持 `$..key` 递归下降收集
        if let recRange = p.range(of: "..") {
            let prefix = String(p[..<recRange.lowerBound])
            let rest = String(p[recRange.upperBound...])
            let startNodes = prefix.isEmpty || prefix == "$" ? [root] : evalJsonPathNodes(root, path: prefix)
            let tokens = tokenizeJsonPath(rest)
            guard let targetKey = tokens.first else { return [] }
            var found: [Any] = []
            for n in startNodes { collectRecursiveJsonKey(n, key: targetKey, out: &found) }
            if tokens.count > 1 {
                let remaining = tokens.dropFirst().joined(separator: ".")
                return found.flatMap { evalJsonPathNodes($0, path: remaining) }
            }
            return found
        }

        let tokens = tokenizeJsonPath(p)
        var current: [Any] = [root]
        for tok in tokens {
            var next: [Any] = []
            if tok == "*" {
                for cur in current {
                    if let arr = cur as? [Any] { next.append(contentsOf: arr) }
                    else if let dict = cur as? [String: Any] { next.append(contentsOf: dict.values) }
                }
            } else if tok.hasPrefix("?(") && tok.hasSuffix(")") {
                let expr = String(tok.dropFirst(2).dropLast(1))
                for cur in current {
                    let items = (cur as? [Any]) ?? [cur]
                    for it in items where evalJsonFilterPredicate(it, expr: expr) {
                        next.append(it)
                    }
                }
            } else if tok.contains(":") {
                let bounds = tok.components(separatedBy: ":")
                for cur in current {
                    guard let arr = cur as? [Any], !arr.isEmpty else { continue }
                    let loRaw = Int(bounds[0]) ?? 0
                    let hiRaw = bounds.count > 1 ? (Int(bounds[1]) ?? arr.count) : arr.count
                    let lo = loRaw < 0 ? max(0, arr.count + loRaw) : min(arr.count, loRaw)
                    let hi = hiRaw < 0 ? max(0, arr.count + hiRaw) : min(arr.count, hiRaw)
                    if lo < hi { next.append(contentsOf: arr[lo..<hi]) }
                }
            } else if let idx = Int(tok) {
                for cur in current {
                    if let arr = cur as? [Any] {
                        let real = idx < 0 ? arr.count + idx : idx
                        if arr.indices.contains(real) { next.append(arr[real]) }
                    } else if let dict = cur as? [String: Any], let v = dict[tok] {
                        next.append(v)
                    }
                }
            } else {
                for cur in current {
                    if let dict = cur as? [String: Any], let v = dict[tok] {
                        next.append(v)
                    } else if let arr = cur as? [Any] {
                        for el in arr {
                            if let d = el as? [String: Any], let v = d[tok] { next.append(v) }
                        }
                    }
                }
            }
            current = next
            if current.isEmpty { break }
        }
        return current
    }

    private func collectRecursiveJsonKey(_ node: Any, key: String, out: inout [Any]) {
        if let dict = node as? [String: Any] {
            if let v = dict[key] { out.append(v) }
            for val in dict.values { collectRecursiveJsonKey(val, key: key, out: &out) }
        } else if let arr = node as? [Any] {
            for item in arr { collectRecursiveJsonKey(item, key: key, out: &out) }
        }
    }

    private func tokenizeJsonPath(_ raw: String) -> [String] {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.hasPrefix("$.") { s = String(s.dropFirst(2)) }
        else if s.hasPrefix("$") { s = String(s.dropFirst(1)) }
        var tokens: [String] = []
        var buf = ""
        var i = s.startIndex
        while i < s.endIndex {
            let c = s[i]
            if c == "." {
                if !buf.isEmpty { tokens.append(buf); buf = "" }
                i = s.index(after: i)
            } else if c == "[" {
                if !buf.isEmpty { tokens.append(buf); buf = "" }
                var depth = 1
                var j = s.index(after: i)
                let start = j
                while j < s.endIndex && depth > 0 {
                    if s[j] == "[" { depth += 1 }
                    else if s[j] == "]" { depth -= 1 }
                    if depth > 0 { j = s.index(after: j) }
                }
                let inner = String(s[start..<j]).trimmingCharacters(in: CharacterSet(charactersIn: " '\""))
                if !inner.isEmpty { tokens.append(inner) }
                i = j < s.endIndex ? s.index(after: j) : s.endIndex
            } else {
                buf.append(c)
                i = s.index(after: i)
            }
        }
        if !buf.isEmpty { tokens.append(buf) }
        return tokens
    }

    private func evalJsonFilterPredicate(_ item: Any, expr: String) -> Bool {
        guard let reg = try? NSRegularExpression(pattern: #"^@\.([A-Za-z0-9_.-]+)\s*(==|!=|>=|<=|>|<)\s*(.+)$"#),
              let m = reg.firstMatch(in: expr, range: NSRange(expr.startIndex..., in: expr)),
              let r1 = Range(m.range(at: 1), in: expr),
              let r2 = Range(m.range(at: 2), in: expr),
              let r3 = Range(m.range(at: 3), in: expr) else { return true }
        let fieldVal = evalJsonFieldCore(item, path: String(expr[r1]))
        let op = String(expr[r2])
        let rhs = String(expr[r3]).trimmingCharacters(in: CharacterSet(charactersIn: " '\""))
        switch op {
        case "==": return fieldVal == rhs
        case "!=": return fieldVal != rhs
        case ">": return (Double(fieldVal) ?? 0) > (Double(rhs) ?? 0)
        case "<": return (Double(fieldVal) ?? 0) < (Double(rhs) ?? 0)
        case ">=": return (Double(fieldVal) ?? 0) >= (Double(rhs) ?? 0)
        case "<=": return (Double(fieldVal) ?? 0) <= (Double(rhs) ?? 0)
        default: return true
        }
    }

    private func evalJsonRule(
        _ obj: Any,
        rule: String?,
        baseUrl: String,
        source: LegadoBookSource,
        vars: LegadoJSRuntime.VarBox? = nil,
        book: BookItem? = nil,
        chapter: ChapterItem? = nil,
        isBulk: Bool = false
    ) -> String {
        guard let rawRule = rule?.trimmingCharacters(in: .whitespacesAndNewlines), !rawRule.isEmpty else { return "" }
        let sharedVars = vars ?? LegadoJSRuntime.VarBox()
        let stages = Self.splitRuleStages(rawRule)
        var value = ""

        for stage in stages {
            switch stage {
            case .rule(let coreExpr):
                if coreExpr.contains("{{") && coreExpr.contains("}}") {
                    value = Self.interpolateJsonTemplate(coreExpr, obj: obj, baseUrl: baseUrl, source: source, vars: sharedVars, jsRuntime: jsRuntime)
                } else {
                    for alt in Self.splitTopLevel(coreExpr, by: "||") {
                        let firstOnly = alt.hasSuffix("###")
                        let cleanAlt = firstOnly ? String(alt.dropLast(3)) : alt
                        let parts = Self.splitTopLevel(cleanAlt, by: "##")
                        var v = evalJsonFieldCore(obj, path: parts[0])
                        if parts.count > 1, !parts[1].isEmpty,
                           let regex = try? NSRegularExpression(pattern: parts[1], options: [.dotMatchesLineSeparators]) {
                            let rep = parts.count > 2 ? parts[2] : ""
                            let rng = NSRange(v.startIndex..., in: v)
                            if firstOnly, let m = regex.firstMatch(in: v, range: rng) {
                                v = rep.isEmpty ? String(v[Range(m.range, in: v)!]) : regex.replacementString(for: m, in: v, offset: 0, template: rep)
                            } else {
                                v = regex.stringByReplacingMatches(in: v, range: rng, withTemplate: rep)
                            }
                        }
                        v = v.trimmingCharacters(in: .whitespacesAndNewlines)
                        if !v.isEmpty { value = v; break }
                    }
                }
            case .js(let js):
                let inputVal: Any = value.isEmpty ? obj : value
                let outcome = jsRuntime.evalSyncWithOutcome(
                    script: js,
                    result: inputVal,
                    baseUrl: baseUrl,
                    source: source,
                    vars: sharedVars,
                    book: book,
                    chapter: chapter,
                    isBulk: isBulk
                )
                if let jsOut = outcome.value {
                    value = jsOut.trimmingCharacters(in: .whitespacesAndNewlines)
                }
            }
        }
        return value
    }

    private func evalJsonFieldCore(_ obj: Any, path: String) -> String {
        let clean = path.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "@json:", with: "")
        guard !clean.isEmpty else { return "" }
        let nodes = evalJsonPathNodes(obj, path: clean)
        let texts = nodes.compactMap { n -> String? in
            if n is NSNull { return nil }
            if let arr = n as? [Any] {
                return arr.map { "\($0)" }.joined(separator: "\n")
            }
            return "\(n)".trimmingCharacters(in: .whitespacesAndNewlines)
        }.filter { !$0.isEmpty }
        return texts.joined(separator: "\n")
    }

    // MARK: - `@put:{...}` / `@get:{...}` & `:regex` AllInOne 辅助

    private func processPutDirectives(_ raw: String, root: Element, baseUrl: String, source: LegadoBookSource, vars: LegadoJSRuntime.VarBox) -> String {
        guard raw.lowercased().contains("@put:{"),
              let reg = try? NSRegularExpression(pattern: #"@put:\{([\s\S]*?)\}"#, options: [.caseInsensitive]) else { return raw }
        var out = raw
        let matches = reg.matches(in: out, range: NSRange(out.startIndex..., in: out)).reversed()
        for m in matches {
            guard let fullR = Range(m.range, in: out), let bodyR = Range(m.range(at: 1), in: out) else { continue }
            let bodyStr = "{\(out[bodyR])}"
            if let jsonNorm = Self.normalizeJsonOrJsLiteral(bodyStr),
               let d = jsonNorm.data(using: .utf8),
               let dict = try? JSONSerialization.jsonObject(with: d) as? [String: Any] {
                for (k, v) in dict {
                    let subRule = "\(v)"
                    if let extracted = evalElementRule(root, rule: subRule, baseUrl: baseUrl, source: source, vars: vars) {
                        vars.map[k] = extracted
                    }
                }
            }
            out.removeSubrange(fullR)
        }
        return out.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func replaceGetDirectives(_ raw: String, vars: LegadoJSRuntime.VarBox) -> String {
        guard raw.lowercased().contains("@get:{"),
              let reg = try? NSRegularExpression(pattern: #"@get:\{([^\}]+)\}"#, options: [.caseInsensitive]) else { return raw }
        var out = raw
        let matches = reg.matches(in: out, range: NSRange(out.startIndex..., in: out)).reversed()
        for m in matches {
            guard let fullR = Range(m.range, in: out), let keyR = Range(m.range(at: 1), in: out) else { continue }
            let k = String(out[keyR]).trimmingCharacters(in: .whitespaces)
            out.replaceSubrange(fullR, with: vars.map[k] ?? "")
        }
        return out
    }

    private static func evalAllInOneRegex(text: String, pattern: String) -> [[String]] {
        guard let regex = try? NSRegularExpression(pattern: pattern, options: [.dotMatchesLineSeparators]) else { return [] }
        let matches = regex.matches(in: text, range: NSRange(text.startIndex..., in: text))
        return matches.map { m in
            var groups: [String] = []
            for i in 0..<m.numberOfRanges {
                if let r = Range(m.range(at: i), in: text) { groups.append(String(text[r])) }
                else { groups.append("") }
            }
            return groups
        }
    }

    private static func applyRegexTemplate(_ template: String, groups: [String]) -> String {
        let core = splitRuleStages(template).compactMap { if case .rule(let r) = $0 { return r }; return nil }.joined()
        var out = core
        for i in stride(from: groups.count - 1, through: 0, by: -1) {
            out = out.replacingOccurrences(of: "$\(i)", with: groups[i])
        }
        return out
    }

    private func evalRegexPostJs(_ value: String, rawRule: String?, baseUrl: String, source: LegadoBookSource, vars: LegadoJSRuntime.VarBox, book: BookItem?) -> String {
        guard let rawRule else { return value }
        let jsStages = Self.splitRuleStages(rawRule).compactMap { if case .js(let j) = $0 { return j }; return nil }
        var cur = value
        for js in jsStages {
            if let v = jsRuntime.eval(script: js, result: cur, baseUrl: baseUrl, source: source, vars: vars, book: book) {
                cur = v
            }
        }
        return cur
    }

    private static func extractImageUrlsFromMixedString(_ text: String) -> [String] {
        var out: [String] = []
        // 提取 `<img src="...">` 与纯文本 URL 行
        if text.contains("<img"), let doc = try? SwiftSoup.parse(text) {
            for img in (try? doc.select("img").array()) ?? [] {
                let cand = ["data-original", "data-src", "src"].compactMap { try? img.attr($0) }.first { !$0.isEmpty } ?? ""
                if !cand.isEmpty { out.append(cand) }
            }
            if !out.isEmpty { return out }
        }
        for line in text.components(separatedBy: .newlines) {
            let t = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if t.hasPrefix("http://") || t.hasPrefix("https://") || t.hasPrefix("//") {
                out.append(t)
            }
        }
        return out
    }

    // MARK: - 静态工具方法（引号/括号感知分词、切片 `!0:-1` 修复、多类名修复、宽松 JSON、严格编码）

    /// 引号与括号感知顶层拆分（杜绝撕裂 `a[data-x='a@b']` 或 `##a||b`）
    static func splitTopLevel(_ s: String, by sep: String) -> [String] {
        guard !sep.isEmpty else { return [s] }
        let chars = Array(s)
        let sepChars = Array(sep)
        let sepLen = sepChars.count
        var parts: [String] = []
        var buf = ""
        var inSq = false
        var inDq = false
        var bracketDepth = 0
        var parenDepth = 0
        var braceDepth = 0
        var i = 0

        while i < chars.count {
            let c = chars[i]
            if c == "'" && !inDq { inSq.toggle(); buf.append(c); i += 1; continue }
            if c == "\"" && !inSq { inDq.toggle(); buf.append(c); i += 1; continue }
            if !inSq && !inDq {
                if c == "[" { bracketDepth += 1 }
                else if c == "]" { bracketDepth = max(0, bracketDepth - 1) }
                else if c == "(" { parenDepth += 1 }
                else if c == ")" { parenDepth = max(0, parenDepth - 1) }
                else if c == "{" { braceDepth += 1 }
                else if c == "}" { braceDepth = max(0, braceDepth - 1) }

                if bracketDepth == 0 && parenDepth == 0 && braceDepth == 0 && i + sepLen <= chars.count {
                    var matched = true
                    for k in 0..<sepLen where chars[i + k] != sepChars[k] { matched = false; break }
                    if matched {
                        parts.append(buf.trimmingCharacters(in: .whitespacesAndNewlines))
                        buf = ""
                        i += sepLen
                        continue
                    }
                }
            }
            buf.append(c)
            i += 1
        }
        parts.append(buf.trimmingCharacters(in: .whitespacesAndNewlines))
        return parts
    }

    static func extractEmbeddedJs(_ raw: String) -> (rule: String, js: String?) {
        let stages = splitRuleStages(raw)
        let r = stages.compactMap { if case .rule(let x) = $0 { return x }; return nil }.joined(separator: "\n")
        let j = stages.compactMap { if case .js(let x) = $0 { return x }; return nil }.joined(separator: "\n")
        return (r, j.isEmpty ? nil : j)
    }

    static func replaceTemplateVars(
        _ template: String,
        key: String,
        rawKey: String,
        page: Int,
        source: LegadoBookSource,
        vars: LegadoJSRuntime.VarBox? = nil,
        jsRuntime: LegadoJSRuntime
    ) -> String {
        var out = template
            .replacingOccurrences(of: "{{key}}", with: key)
            .replacingOccurrences(of: "{{page}}", with: "\(page)")
            .replacingOccurrences(of: "{{page-1}}", with: "\(max(0, page - 1))")
        if let regex = try? NSRegularExpression(pattern: "\\{\\{([\\s\\S]+?)\\}\\}") {
            let matches = regex.matches(in: out, range: NSRange(out.startIndex..., in: out)).reversed()
            for m in matches {
                guard let fullRange = Range(m.range, in: out),
                      let exprRange = Range(m.range(at: 1), in: out) else { continue }
                let expr = String(out[exprRange]).trimmingCharacters(in: .whitespaces)
                if let val = jsRuntime.eval(script: expr, result: rawKey, baseUrl: source.bookSourceUrl, source: source, key: rawKey, page: page, vars: vars) {
                    out.replaceSubrange(fullRange, with: val)
                }
            }
        }
        return out
    }

    private static func interpolateJsonTemplate(
        _ template: String,
        obj: Any,
        baseUrl: String,
        source: LegadoBookSource,
        vars: LegadoJSRuntime.VarBox,
        jsRuntime: LegadoJSRuntime
    ) -> String {
        guard let regex = try? NSRegularExpression(pattern: "\\{\\{([\\s\\S]+?)\\}\\}") else { return template }
        var out = template
        let matches = regex.matches(in: out, range: NSRange(out.startIndex..., in: out)).reversed()
        for m in matches {
            guard let fullRange = Range(m.range, in: out),
                  let exprRange = Range(m.range(at: 1), in: out) else { continue }
            let expr = String(out[exprRange]).trimmingCharacters(in: .whitespaces)
            let replacement: String
            if expr.hasPrefix("$.") || expr.hasPrefix("$[") {
                let clean = expr.replacingOccurrences(of: "$.", with: "").replacingOccurrences(of: "$", with: "")
                var cur: Any = obj
                var found = true
                for k in clean.split(separator: ".").map(String.init) {
                    if let d = cur as? [String: Any], let next = d[k] { cur = next }
                    else { found = false; break }
                }
                replacement = found ? "\(cur)" : ""
            } else {
                replacement = jsRuntime.eval(script: expr, result: obj, baseUrl: baseUrl, source: source, vars: vars) ?? ""
            }
            out.replaceSubrange(fullRange, with: replacement)
        }
        return out
    }

    private static func interpolateElementTemplate(
        _ template: String,
        root: Element,
        baseUrl: String,
        source: LegadoBookSource,
        engine: BookSourceEngine,
        vars: LegadoJSRuntime.VarBox
    ) -> String {
        guard let regex = try? NSRegularExpression(pattern: "\\{\\{([\\s\\S]+?)\\}\\}") else { return template }
        var out = template
        let matches = regex.matches(in: out, range: NSRange(out.startIndex..., in: out)).reversed()
        for m in matches {
            guard let fullRange = Range(m.range, in: out),
                  let exprRange = Range(m.range(at: 1), in: out) else { continue }
            var expr = String(out[exprRange]).trimmingCharacters(in: .whitespaces)
            if expr.hasPrefix("@@") { expr = String(expr.dropFirst(2)) }
            let val = engine.evalElementRule(root, rule: expr, baseUrl: baseUrl, source: source, vars: vars) ?? ""
            out.replaceSubrange(fullRange, with: val)
        }
        return out
    }

    /// 增强型 CSS & 切片分离：完整支持 `[a:b]`、`[-1:0]`、`[!0:5]`、`[0]`、`.0`、`.-1`、`!0:-1` 与多类名 `class.foo bar` -> `.foo.bar`
    static func splitCssAndSlice(_ rawStep: String) -> (String, String?) {
        var s = rawStep.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.hasPrefix("@css:") {
            return (String(s.dropFirst(5)).trimmingCharacters(in: .whitespaces), nil)
        }
        var sliceSpec: String? = nil

        // 1. 优先识别末尾方括号切片 `[!0:5]` / `[-1:0]` / `[0:10]` / `[0]`（不误伤 CSS 属性选择器 `[data-bid]`）
        if let brReg = try? NSRegularExpression(pattern: #"^(.*)\[([!-]?[0-9:,-]+)\]$"#),
           let m = brReg.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)),
           let r1 = Range(m.range(at: 1), in: s),
           let r2 = Range(m.range(at: 2), in: s) {
            s = String(s[r1])
            sliceSpec = String(s[r2])
        } else if let bangIdx = s.firstIndex(of: "!") {
            sliceSpec = String(s[bangIdx...])
            s = String(s[..<bangIdx])
        } else if let dotIdx = s.lastIndex(of: ".") {
            let tail = String(s[s.index(after: dotIdx)...])
            if !tail.isEmpty && tail.allSatisfy({ $0.isNumber || $0 == "-" || $0 == ":" || $0 == "," }) {
                sliceSpec = tail
                s = String(s[..<dotIdx])
            }
        }

        // 多类名 `class.foo bar` -> `.foo.bar`
        if s.hasPrefix("class.") {
            let classes = String(s.dropFirst(6)).split(whereSeparator: { $0 == " " || $0 == "." }).map { ".\($0)" }
            s = classes.joined()
        } else if s.hasPrefix("id.") {
            s = "#" + String(s.dropFirst(3)).trimmingCharacters(in: .whitespaces)
        } else if s.hasPrefix("tag.") {
            s = String(s.dropFirst(4)).trimmingCharacters(in: .whitespaces)
        } else {
            s = s.replacingOccurrences(of: "class.", with: ".")
                .replacingOccurrences(of: "id.", with: "#")
                .replacingOccurrences(of: "tag.", with: "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return (s, sliceSpec)
    }

    /// 完整支持 Legado 切片语法：正向 `[0:5]`、倒序 `[-1:0]`、多下标 `0,2,-1`、排除 `!0:3` 与 `!0:-1`（仅排除首尾而非全灭！）
    static func applyIndexSlice(_ list: [Element], spec: String?) -> [Element] {
        guard let spec = spec?.trimmingCharacters(in: .whitespaces), !spec.isEmpty, !list.isEmpty else {
            return list
        }
        let exclude = spec.hasPrefix("!")
        let body = exclude ? String(spec.dropFirst()) : spec

        // 专门处理 Legado `!0:-1`（排除首尾两项，而非 0..last 全灭！）
        if exclude && body == "0:-1" {
            if list.count <= 2 { return [] }
            return Array(list[1..<(list.count - 1)])
        }

        var orderedIndices: [Int] = []
        var indexSet = Set<Int>()
        for token in body.components(separatedBy: ",") {
            let t = token.trimmingCharacters(in: .whitespaces)
            if t.contains(":") {
                let bounds = t.components(separatedBy: ":")
                let loRaw = bounds[0].isEmpty ? 0 : (Int(bounds[0]) ?? 0)
                let hiRaw = (bounds.count > 1 && !bounds[1].isEmpty) ? (Int(bounds[1]) ?? (list.count - 1)) : (list.count - 1)
                let lo = loRaw < 0 ? max(0, list.count + loRaw) : min(list.count - 1, loRaw)
                let hi = hiRaw < 0 ? max(0, list.count + hiRaw) : min(list.count - 1, hiRaw)
                if lo <= hi {
                    for i in lo...hi where indexSet.insert(i).inserted { orderedIndices.append(i) }
                } else {
                    // 倒序切片（如 `[-1:0]` 用于 69 书吧等倒序目录！）
                    for i in stride(from: lo, through: hi, by: -1) where indexSet.insert(i).inserted { orderedIndices.append(i) }
                }
            } else if let raw = Int(t) {
                let idx = raw < 0 ? list.count + raw : raw
                if list.indices.contains(idx) && indexSet.insert(idx).inserted { orderedIndices.append(idx) }
            }
        }
        if exclude {
            return list.enumerated().compactMap { indexSet.contains($0.offset) ? nil : $0.element }
        } else {
            return orderedIndices.compactMap { list.indices.contains($0) ? list[$0] : nil }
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

    static func htmlToParagraphs(_ html: String) -> String {
        var s = html
        for tag in ["<br>", "<br/>", "<br />", "</p>", "</div>", "</li>"] {
            s = s.replacingOccurrences(of: tag, with: "\n", options: .caseInsensitive)
        }
        let cleaned = s.replacingOccurrences(of: "<script[\\s\\S]*?</script>", with: "", options: [.regularExpression, .caseInsensitive])
            .replacingOccurrences(of: "<style[\\s\\S]*?</style>", with: "", options: [.regularExpression, .caseInsensitive])
            .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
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

    /// 严格 RFC 3986 百分号编码（正确编码 `&` / `=` / `+` / 空格，兼容 GBK/GB18030）
    static func percentEncode(_ text: String, charset: String) -> String {
        let lower = charset.lowercased()
        let bytesData: Data
        if lower.contains("gbk") || lower.contains("gb2312") || lower.contains("gb18030") {
            let gbkEnc = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)))
            bytesData = text.data(using: gbkEnc) ?? Data(text.utf8)
        } else {
            bytesData = Data(text.utf8)
        }
        return bytesData.map { byte -> String in
            let isUnreserved = (byte >= 0x30 && byte <= 0x39)
                || (byte >= 0x41 && byte <= 0x5A)
                || (byte >= 0x61 && byte <= 0x7A)
                || byte == 0x2D || byte == 0x2E || byte == 0x5F || byte == 0x7E
            return isUnreserved ? String(UnicodeScalar(byte)) : String(format: "%%%02X", byte)
        }.joined()
    }

    static func encodeStringData(_ text: String, charset: String) -> Data {
        let lower = charset.lowercased()
        if lower.contains("gbk") || lower.contains("gb2312") || lower.contains("gb18030") {
            let gbkEnc = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)))
            if let d = text.data(using: gbkEnc) { return d }
        }
        return Data(text.utf8)
    }

    /// 宽松 JSON / 单引号 JS 对象字面量归一化（解决起点等单引号 `header` 解析失败）
    static func normalizeJsonOrJsLiteral(_ raw: String) -> String? {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard t.hasPrefix("{") || t.hasPrefix("[") else { return nil }
        if let d = t.data(using: .utf8), (try? JSONSerialization.jsonObject(with: d)) != nil {
            return t
        }
        return LegadoJSRuntime.jsObjectLiteralToJson(t)
    }

    static func parseHeaderMap(_ raw: String?) -> [String: String] {
        guard let raw = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              let norm = normalizeJsonOrJsLiteral(raw),
              let data = norm.data(using: .utf8),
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

    /// 定位 `,{` 拆分 URL 与 Legado 选项对象（修复 URL 含逗号被误拆与单引号 Option 失效两大 Bug！）
    static func splitUrlAndOption(_ raw: String) -> (String, [String: Any]?) {
        guard let optRange = raw.range(of: ",{") else {
            // 兼容 `, {` 带空格情况
            if let reg = try? NSRegularExpression(pattern: #",\s*\{"#),
               let m = reg.firstMatch(in: raw, range: NSRange(raw.startIndex..., in: raw)),
               let r = Range(m.range, in: raw) {
                let urlPart = String(raw[..<r.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
                let tail = "{" + String(raw[r.upperBound...]).trimmingCharacters(in: .whitespacesAndNewlines)
                if let norm = normalizeJsonOrJsLiteral(tail),
                   let data = norm.data(using: .utf8),
                   let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                    return (urlPart, obj)
                }
            }
            return (raw, nil)
        }
        let urlPart = String(raw[..<optRange.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
        let tail = String(raw[raw.index(after: optRange.lowerBound)...]).trimmingCharacters(in: .whitespacesAndNewlines)
        if let norm = normalizeJsonOrJsLiteral(tail),
           let data = norm.data(using: .utf8),
           let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            return (urlPart, obj)
        }
        return (raw, nil)
    }

    static func resolveUrl(base: String, relative: String) -> String {
        let rel = relative.trimmingCharacters(in: .whitespacesAndNewlines)
        if rel.isEmpty { return "" }
        if rel.hasPrefix("http://") || rel.hasPrefix("https://") { return rel }
        if rel.hasPrefix("//") { return "https:\(rel)" }
        let cleanBase = splitUrlAndOption(base).0
        if let baseURL = URL(string: normalizeUrl(cleanBase)),
           let resolved = URL(string: rel, relativeTo: baseURL)?.absoluteString {
            return resolved
        }
        return rel
    }

    static func normalizeUrl(_ raw: String) -> String {
        let withoutFragment = raw.components(separatedBy: "#").first ?? raw
        let trimmed = withoutFragment.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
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

    static func encodeNonAsciiUrlBytes(_ s: String) -> String {
        var out = ""
        out.reserveCapacity(s.count)
        for scalar in s.unicodeScalars {
            let v = scalar.value
            if v > 0x20 && v < 0x7F && scalar != "\"" && scalar != "<" && scalar != ">" && scalar != "{" && scalar != "}" && scalar != "|" && scalar != "\\" && scalar != "^" && scalar != "`" {
                out.unicodeScalars.append(scalar)
            } else {
                for b in String(scalar).utf8 { out += String(format: "%%%02X", b) }
            }
        }
        return out
    }

    private static func punycodeEncodeLabel(_ input: String) -> String {
        let base = 36, tmin = 1, tmax = 26, skew = 38, damp = 700
        let scalars = input.lowercased().unicodeScalars.map { Int($0.value) }
        var output: [Character] = []
        for cp in scalars where cp < 0x80 { output.append(Character(UnicodeScalar(cp)!)) }
        let basicCount = output.count
        var handled = basicCount
        if basicCount > 0 { output.append("-") }
        var n = 0x80, delta = 0, bias = 72

        func encodeDigit(_ d: Int) -> Character {
            Character(UnicodeScalar(d < 26 ? (97 + d) : (48 + d - 26))!)
        }
        func adapt(_ dIn: Int, _ numPoints: Int, _ firstTime: Bool) -> Int {
            var d = firstTime ? (dIn / damp) : (dIn >> 1)
            d += d / numPoints
            var k = 0
            while d > ((base - tmin) * tmax) / 2 { d /= (base - tmin); k += base }
            return k + (((base - tmin + 1) * d) / (d + skew))
        }
        while handled < scalars.count {
            let m = scalars.filter { $0 >= n }.min() ?? n
            delta += (m - n) * (handled + 1)
            n = m
            for cp in scalars {
                if cp < n { delta += 1 }
                if cp == n {
                    var q = delta, k = base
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
            delta += 1; n += 1
        }
        return "xn--" + String(output)
    }

    static func sanitizeHeaderValue(_ raw: String?) -> String? {
        guard let raw = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else { return nil }
        let noOpt = splitUrlAndOption(raw).0
        let noFragment = noOpt.components(separatedBy: "#").first ?? noOpt
        let ascii = noFragment.unicodeScalars.filter { $0.value >= 0x20 && $0.value <= 0x7E }
        let cleaned = String(String.UnicodeScalarView(ascii)).trimmingCharacters(in: .whitespacesAndNewlines)
        return cleaned.isEmpty ? nil : cleaned
    }

    /// 优先尊重响应头 Content-Type 与 HTML `<meta charset>` 字符集声明，避免 GBK 站点误判
    static func decodeText(_ data: Data, response: URLResponse) -> String {
        let gbkEnc = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)))
        if let encName = response.textEncodingName?.lowercased(),
           (encName.contains("gbk") || encName.contains("gb2312") || encName.contains("gb18030")),
           let gbk = String(data: data, encoding: gbkEnc) {
            return gbk
        }
        // 扫描前 1024 字节 ASCII 片段检查 <meta charset="gbk">
        let headStr = String(decoding: data.prefix(1024), as: UTF8.self).lowercased()
        if headStr.contains("charset=gb") || headStr.contains("charset=\"gb") || headStr.contains("charset='gb") {
            if let gbk = String(data: data, encoding: gbkEnc) { return gbk }
        }
        if let utf8 = String(data: data, encoding: .utf8), !utf8.contains("\u{FFFD}") {
            return utf8.replacingOccurrences(of: "\u{FEFF}", with: "")
        }
        return String(data: data, encoding: gbkEnc) ?? String(decoding: data, as: UTF8.self)
    }

    static func catalogCode(prefix: String, seed: String) -> String {
        var hash: UInt64 = 5381
        for byte in seed.utf8 { hash = ((hash << 5) &+ hash) &+ UInt64(byte) }
        return "\(prefix)-\(Int(hash % 89999) + 10000)"
    }
}
