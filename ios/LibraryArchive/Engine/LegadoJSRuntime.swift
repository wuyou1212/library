import CommonCrypto
import CryptoKit
import Foundation
import JavaScriptCore
import SwiftSoup

/// Legado 3.0 满血 JavaScript 规则执行沙箱（1:1 复刻 Android `LegadoJsRuntime.kt`）
/// - JS 对象/数组返回值自动 `JSON.stringify`，彻底消除 `"[object Object]"`；
/// - 跨阶段共享变量 `VarBox` + 书源/书籍级持久化 KV + `cache` 缓存 + `source.jsLib` 预加载；
/// - 完整支持 `java.startBrowserAwait/startBrowser`、`java.getElement/getElements`（返回真实 DOM 代理对象）、`java.get(key)` 与 `java.get(url, headers)` 双重载、`java.post/connect/ajax/ajaxAll/webView`、`java.setContent`、`createSymmetricCrypto`（AES/DES 加解密）、SHA1/SHA256/HMAC、真实繁简转换 `t2s`；
/// - 内置 `jsObjectLiteralToJson` 宽松解析单引号 / 无引号键 JS 对象字面量（修复起点等书源 `header` 与 URL Option 解析）。
final class LegadoJSRuntime {
    final class VarBox {
        var map: [String: String] = [:]
        init(_ initial: [String: String] = [:]) { self.map = initial }
    }

    struct EvalOutcome {
        let value: String?
        let verificationRequired: SourceVerificationRequiredError?
    }

    private static let storeLock = NSLock()
    private static var sourceVariables: [String: String] = [:]
    private static var sourceKvStore: [String: [String: String]] = [:]
    private static var sourceLoginHeaders: [String: String] = [:]
    private static var bookVarsStore: [String: [String: String]] = [:]
    private static var sharedCache: [String: String] = [:]
    private static var memoryCache: [String: String] = [:]

    private let jsQueue = DispatchQueue(label: "com.sujuan.archive.legadojs", qos: .userInitiated, attributes: .concurrent)
    private let session: URLSession

    init(session: URLSession) {
        self.session = session
    }

    /// 将单引号/未加引号键的 JS 对象字面量安全转为标准 JSON（1:1 对齐 Android `jsObjectLiteralToJson`）
    static func jsObjectLiteralToJson(_ literal: String) -> String? {
        let trimmed = literal.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.hasPrefix("{") || trimmed.hasPrefix("[") else { return nil }
        guard let ctx = JSContext() else { return nil }
        ctx.exceptionHandler = { _, _ in }
        guard let val = ctx.evaluateScript("JSON.stringify((\(trimmed)))"),
              !val.isUndefined, !val.isNull else { return nil }
        let s = val.toString() ?? ""
        return (s.hasPrefix("{") || s.hasPrefix("[")) ? s : nil
    }

    func evalAsync(
        script: String,
        result: Any?,
        baseUrl: String,
        source: LegadoBookSource,
        src: String = "",
        key: String = "",
        page: Int = 1,
        vars: VarBox? = nil,
        book: BookItem? = nil,
        chapter: ChapterItem? = nil,
        isBulk: Bool = false,
        ruleStringEvaluator: ((String, String) -> String)? = nil,
        ruleListEvaluator: ((String, String) -> [String])? = nil,
        ruleElementsEvaluator: ((String, String) -> [Element])? = nil
    ) async -> EvalOutcome {
        await withCheckedContinuation { cont in
            jsQueue.async {
                let outcome = self.evalSyncWithOutcome(
                    script: script,
                    result: result,
                    baseUrl: baseUrl,
                    source: source,
                    src: src,
                    key: key,
                    page: page,
                    vars: vars,
                    book: book,
                    chapter: chapter,
                    isBulk: isBulk,
                    ruleStringEvaluator: ruleStringEvaluator,
                    ruleListEvaluator: ruleListEvaluator,
                    ruleElementsEvaluator: ruleElementsEvaluator
                )
                cont.resume(returning: outcome)
            }
        }
    }

    func eval(
        script: String,
        result: Any?,
        baseUrl: String,
        source: LegadoBookSource,
        src: String = "",
        key: String = "",
        page: Int = 1,
        vars: VarBox? = nil,
        book: BookItem? = nil,
        chapter: ChapterItem? = nil,
        isBulk: Bool = false,
        ruleEvaluator: ((String) -> String)? = nil
    ) -> String? {
        evalSyncWithOutcome(
            script: script,
            result: result,
            baseUrl: baseUrl,
            source: source,
            src: src,
            key: key,
            page: page,
            vars: vars,
            book: book,
            chapter: chapter,
            isBulk: isBulk,
            ruleStringEvaluator: ruleEvaluator.map { fn in { _, r in fn(r) } }
        ).value
    }

    func evalSyncWithOutcome(
        script: String,
        result: Any?,
        baseUrl: String,
        source: LegadoBookSource,
        src: String = "",
        key: String = "",
        page: Int = 1,
        vars: VarBox? = nil,
        book: BookItem? = nil,
        chapter: ChapterItem? = nil,
        isBulk: Bool = false,
        ruleStringEvaluator: ((String, String) -> String)? = nil,
        ruleListEvaluator: ((String, String) -> [String])? = nil,
        ruleElementsEvaluator: ((String, String) -> [Element])? = nil
    ) -> EvalOutcome {
        let trimmed = script.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed.count <= 140_000 else {
            return EvalOutcome(value: result.map { "\($0)" }, verificationRequired: nil)
        }
        guard let ctx = JSContext() else {
            return EvalOutcome(value: nil, verificationRequired: nil)
        }
        ctx.exceptionHandler = { _, _ in }

        let localVars = vars ?? VarBox()
        let contentBox = VarBox(["__content__": src.isEmpty ? (result.map { "\($0)" } ?? "") : src])
        var capturedVerification: SourceVerificationRequiredError? = nil

        ctx.setObject(result ?? "", forKeyedSubscript: "result" as NSString)
        ctx.setObject(baseUrl, forKeyedSubscript: "baseUrl" as NSString)
        ctx.setObject(contentBox.map["__content__"] ?? "", forKeyedSubscript: "src" as NSString)
        ctx.setObject(key, forKeyedSubscript: "key" as NSString)
        ctx.setObject(page, forKeyedSubscript: "page" as NSString)
        ctx.setObject(chapter?.title ?? book?.title ?? "", forKeyedSubscript: "title" as NSString)

        let sourceKey = source.bookSourceUrl
        let bookId = book?.id ?? ""

        // Book / Chapter / Source 基础数据
        let bookDict: [String: Any] = [
            "name": book?.title ?? "",
            "author": book?.author ?? "",
            "bookUrl": book?.bookUrl ?? "",
            "tocUrl": book?.tocUrl ?? "",
            "origin": book?.sourceId ?? sourceKey,
            "originName": book?.sourceName ?? source.bookSourceName,
            "coverUrl": book?.coverUrl ?? "",
            "intro": book?.description ?? "",
            "kind": book?.status ?? "",
            "latestChapterTitle": book?.latestChapter ?? "",
            "wordCount": book?.wordCount ?? "",
            "durChapterIndex": book?.lastChapterIndex ?? 0,
            "durChapterTitle": book?.lastChapterTitle ?? "",
            "totalChapterNum": book?.totalChapters ?? 0
        ]
        let chapterDict: [String: Any] = [
            "title": chapter?.title ?? "",
            "url": chapter?.url ?? "",
            "index": chapter?.index ?? 0
        ]
        ctx.setObject(bookDict, forKeyedSubscript: "__bookInit" as NSString)
        ctx.setObject(chapterDict, forKeyedSubscript: "__chapterInit" as NSString)
        ctx.setObject(sourceKey, forKeyedSubscript: "__sourceKey" as NSString)
        ctx.setObject(source.bookSourceName, forKeyedSubscript: "__sourceName" as NSString)
        ctx.setObject(source.bookSourceGroup ?? "", forKeyedSubscript: "__sourceGroup" as NSString)
        ctx.setObject(source.bookSourceComment ?? "", forKeyedSubscript: "__sourceComment" as NSString)
        ctx.setObject(source.loginUrl ?? "", forKeyedSubscript: "__sourceLoginUrl" as NSString)
        ctx.setObject(source.header ?? "", forKeyedSubscript: "__sourceHeader" as NSString)
        ctx.setObject(BookSourceEngine.defaultUserAgent, forKeyedSubscript: "__defaultUA" as NSString)

        // Source / Book / Local / Cache 变量读写桥
        let srcGetVar: @convention(block) () -> String = {
            Self.storeLock.lock(); defer { Self.storeLock.unlock() }
            return Self.sourceVariables[sourceKey] ?? ""
        }
        let srcSetVar: @convention(block) (String) -> Void = { v in
            Self.storeLock.lock(); defer { Self.storeLock.unlock() }
            Self.sourceVariables[sourceKey] = String(v.prefix(16_384))
        }
        let srcPutKv: @convention(block) (String, String) -> String = { k, v in
            Self.storeLock.lock(); defer { Self.storeLock.unlock() }
            var map = Self.sourceKvStore[sourceKey] ?? [:]
            map[k] = String(v.prefix(8192))
            Self.sourceKvStore[sourceKey] = map
            return v
        }
        let srcGetKv: @convention(block) (String) -> String = { k in
            Self.storeLock.lock(); defer { Self.storeLock.unlock() }
            return Self.sourceKvStore[sourceKey]?[k] ?? ""
        }
        let srcGetLoginHeader: @convention(block) () -> String = {
            Self.storeLock.lock(); defer { Self.storeLock.unlock() }
            return Self.sourceLoginHeaders[sourceKey] ?? source.header ?? ""
        }
        let srcPutLoginHeader: @convention(block) (String) -> Void = { h in
            Self.storeLock.lock(); defer { Self.storeLock.unlock() }
            if h.isEmpty { Self.sourceLoginHeaders.removeValue(forKey: sourceKey) }
            else { Self.sourceLoginHeaders[sourceKey] = String(h.prefix(8192)) }
        }

        let putLocal: @convention(block) (String, String) -> String = { k, v in
            localVars.map[k] = v
            if !bookId.isEmpty {
                Self.storeLock.lock()
                var bm = Self.bookVarsStore[bookId] ?? [:]
                bm[k] = v
                Self.bookVarsStore[bookId] = bm
                Self.storeLock.unlock()
            }
            return v
        }
        let getLocal: @convention(block) (String) -> String = { k in
            if let v = localVars.map[k] { return v }
            if !bookId.isEmpty {
                Self.storeLock.lock(); defer { Self.storeLock.unlock() }
                return Self.bookVarsStore[bookId]?[k] ?? ""
            }
            return ""
        }

        let cacheGet: @convention(block) (String) -> Any = { k in
            Self.storeLock.lock(); defer { Self.storeLock.unlock() }
            return Self.sharedCache[k] as Any
        }
        let cachePut: @convention(block) (String, String) -> Void = { k, v in
            Self.storeLock.lock(); defer { Self.storeLock.unlock() }
            if Self.sharedCache.count < 512 { Self.sharedCache[k] = String(v.prefix(32_768)) }
        }
        let cacheDel: @convention(block) (String) -> Void = { k in
            Self.storeLock.lock(); defer { Self.storeLock.unlock() }
            Self.sharedCache.removeValue(forKey: k)
            Self.memoryCache.removeValue(forKey: k)
        }
        let memGet: @convention(block) (String) -> Any = { k in
            Self.storeLock.lock(); defer { Self.storeLock.unlock() }
            return (Self.memoryCache[k] ?? Self.sharedCache[k]) as Any
        }
        let memPut: @convention(block) (String, String) -> Void = { k, v in
            Self.storeLock.lock(); defer { Self.storeLock.unlock() }
            if Self.memoryCache.count < 512 { Self.memoryCache[k] = String(v.prefix(32_768)) }
        }

        // 网络同步请求桥（返回完整 {body, url, code, headers}）
        let syncFetchFull: @convention(block) (String, String, String, String) -> [String: Any] = { [weak self] urlStr, method, bodyStr, headersJson in
            guard let self else { return ["body": "", "url": urlStr, "code": 0, "headers": [:]] }
            return self.performSyncHttpFull(
                urlStr: urlStr,
                baseUrl: baseUrl,
                method: method,
                bodyStr: bodyStr,
                headersJson: headersJson,
                sourceHeaders: BookSourceEngine.parseHeaderMap(source.header)
            )
        }

        // 无头 WebView 抓取桥（java.webView(html, url, js)）
        let webViewBridge: @convention(block) (String, String, String) -> String = { htmlArg, urlArg, jsArg in
            if isBulk { return htmlArg }
            let target = urlArg.trimmingCharacters(in: .whitespacesAndNewlines)
            guard target.hasPrefix("http") else { return htmlArg }
            let sem = DispatchSemaphore(value: 0)
            var out = htmlArg
            Task { @MainActor in
                let hdrs = BookSourceEngine.parseHeaderMap(source.header)
                if let res = try? await HeadlessWebFetcher.shared.fetchRenderedHtml(
                    urlString: target,
                    headers: hdrs,
                    customJs: jsArg.isEmpty ? nil : jsArg,
                    waitSeconds: 1.5,
                    timeoutSeconds: 12.0
                ) {
                    out = res.html
                }
                sem.signal()
            }
            _ = sem.wait(timeout: .now() + 13.0)
            return out
        }

        // 前台验证触发桥（java.startBrowserAwait / startBrowser）
        let startBrowserBridge: @convention(block) (String, String) -> Void = { targetUrl, titleStr in
            guard !isBulk else { return }
            let fallback = (source.loginUrl?.isEmpty == false) ? source.loginUrl! : source.bookSourceUrl
            let resolved = BookSourceEngine.resolveUrl(base: baseUrl, relative: targetUrl.isEmpty ? fallback : targetUrl)
            let msg = titleStr.isEmpty
                ? (source.bookSourceComment?.replacingOccurrences(of: "\n", with: " ").prefix(90).description ?? "该书源需要打开内置网页写入 Cookie 或完成验证")
                : titleStr
            capturedVerification = SourceVerificationRequiredError(
                targetUrl: resolved,
                sourceName: source.bookSourceName,
                statusCode: 403,
                reason: msg
            )
        }

        // Cookie 读写桥
        let getCookieFn: @convention(block) (String) -> String = { targetUrl in
            let norm = BookSourceEngine.normalizeUrl(targetUrl.isEmpty ? baseUrl : targetUrl)
            guard let u = URL(string: norm),
                  let cookies = HTTPCookieStorage.shared.cookies(for: u) else { return "" }
            return cookies.map { "\($0.name)=\($0.value)" }.joined(separator: "; ")
        }
        let setCookieFn: @convention(block) (String, String) -> Void = { targetUrl, cookieStr in
            let norm = BookSourceEngine.normalizeUrl(targetUrl.isEmpty ? baseUrl : targetUrl)
            guard let host = URL(string: norm)?.host else { return }
            for part in cookieStr.components(separatedBy: ";") {
                let t = part.trimmingCharacters(in: .whitespacesAndNewlines)
                guard let eq = t.firstIndex(of: "=") else { continue }
                let k = String(t[..<eq]).trimmingCharacters(in: .whitespaces)
                let v = String(t[t.index(after: eq)...]).trimmingCharacters(in: .whitespaces)
                if !k.isEmpty, let c = HTTPCookie(properties: [.domain: host, .path: "/", .name: k, .value: v, .expires: Date().addingTimeInterval(7 * 86400)]) {
                    HTTPCookieStorage.shared.setCookie(c)
                }
            }
        }
        let removeCookieFn: @convention(block) (String) -> Void = { targetUrl in
            let norm = BookSourceEngine.normalizeUrl(targetUrl.isEmpty ? baseUrl : targetUrl)
            guard let host = URL(string: norm)?.host else { return }
            for c in HTTPCookieStorage.shared.cookies ?? [] {
                if c.domain.localizedCaseInsensitiveContains(host) || host.localizedCaseInsensitiveContains(c.domain.trimmingCharacters(in: CharacterSet(charactersIn: "."))) {
                    HTTPCookieStorage.shared.deleteCookie(c)
                }
            }
        }

        // 内容 / 规则 / DOM 元素桥
        let setContentFn: @convention(block) (String) -> Void = { c in contentBox.map["__content__"] = c }
        let evalRuleStrFn: @convention(block) (String, String) -> String = { rule, customContent in
            let target = customContent.isEmpty ? (contentBox.map["__content__"] ?? "") : customContent
            return ruleStringEvaluator?(target, rule) ?? ""
        }
        let evalRuleListFn: @convention(block) (String, String) -> [String] = { rule, customContent in
            let target = customContent.isEmpty ? (contentBox.map["__content__"] ?? "") : customContent
            return ruleListEvaluator?(target, rule) ?? []
        }
        let evalElementsFn: @convention(block) (String) -> [[String: Any]] = { rule in
            let target = contentBox.map["__content__"] ?? ""
            let els = ruleElementsEvaluator?(target, rule) ?? []
            return els.map { el in
                var attrs: [String: String] = [:]
                if let attrList = el.getAttributes() {
                    for a in attrList { attrs[a.getKey()] = a.getValue() }
                }
                return [
                    "text": (try? el.text()) ?? "",
                    "ownText": el.ownText(),
                    "html": (try? el.html()) ?? "",
                    "outerHtml": (try? el.outerHtml()) ?? "",
                    "tagName": el.tagName(),
                    "attrs": attrs
                ]
            }
        }

        // 编解码与加解密桥
        let b64Enc: @convention(block) (String) -> String = { Data($0.utf8).base64EncodedString() }
        let b64Dec: @convention(block) (String, String) -> String = { s, charset in
            let clean = s.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let d = Data(base64Encoded: clean, options: .ignoreUnknownCharacters) else { return "" }
            if charset.lowercased().contains("gb") {
                let gbkEnc = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)))
                return String(data: d, encoding: gbkEnc) ?? String(decoding: d, as: UTF8.self)
            }
            return String(decoding: d, as: UTF8.self)
        }
        let hexEnc: @convention(block) (String) -> String = { Data($0.utf8).map { String(format: "%02x", $0) }.joined() }
        let hexDec: @convention(block) (String) -> String = { Self.hexDecode($0) }
        let md5Fn: @convention(block) (String) -> String = { Self.md5Hex($0) }
        let sha1Fn: @convention(block) (String) -> String = { Insecure.SHA1.hash(data: Data($0.utf8)).map { String(format: "%02x", $0) }.joined() }
        let sha256Fn: @convention(block) (String) -> String = { SHA256.hash(data: Data($0.utf8)).map { String(format: "%02x", $0) }.joined() }
        let hmacHexFn: @convention(block) (String, String, String) -> String = { dataStr, keyStr, algo in
            Self.hmac(data: dataStr, key: keyStr, algorithm: algo, asBase64: false)
        }
        let hmacB64Fn: @convention(block) (String, String, String) -> String = { dataStr, keyStr, algo in
            Self.hmac(data: dataStr, key: keyStr, algorithm: algo, asBase64: true)
        }
        let symCryptoFn: @convention(block) (String, String, String, String, Bool, Bool) -> String = { input, transformation, key, iv, isEncrypt, outputHex in
            Self.symmetricCrypt(input: input, transformation: transformation, key: key, iv: iv, encrypt: isEncrypt, outputHex: outputHex)
        }
        let encUriFn: @convention(block) (String, String) -> String = { BookSourceEngine.percentEncode($0, charset: $1) }
        let decUriFn: @convention(block) (String) -> String = { $0.removingPercentEncoding ?? $0 }
        let toUrlFn: @convention(block) (String, String) -> String = { rel, b in
            BookSourceEngine.resolveUrl(base: b.isEmpty ? baseUrl : b, relative: rel)
        }
        let htmlFmtFn: @convention(block) (String) -> String = { BookSourceEngine.htmlToParagraphs($0) }
        let t2sFn: @convention(block) (String) -> String = { SearchRelevance.toSimplified($0) }
        let uuidFn: @convention(block) () -> String = { UUID().uuidString.lowercased() }

        ctx.setObject(unsafeBitCast(srcGetVar, to: AnyObject.self), forKeyedSubscript: "__srcGetVar" as NSString)
        ctx.setObject(unsafeBitCast(srcSetVar, to: AnyObject.self), forKeyedSubscript: "__srcSetVar" as NSString)
        ctx.setObject(unsafeBitCast(srcPutKv, to: AnyObject.self), forKeyedSubscript: "__srcPutKv" as NSString)
        ctx.setObject(unsafeBitCast(srcGetKv, to: AnyObject.self), forKeyedSubscript: "__srcGetKv" as NSString)
        ctx.setObject(unsafeBitCast(srcGetLoginHeader, to: AnyObject.self), forKeyedSubscript: "__srcGetLoginHeader" as NSString)
        ctx.setObject(unsafeBitCast(srcPutLoginHeader, to: AnyObject.self), forKeyedSubscript: "__srcPutLoginHeader" as NSString)
        ctx.setObject(unsafeBitCast(putLocal, to: AnyObject.self), forKeyedSubscript: "__putVar" as NSString)
        ctx.setObject(unsafeBitCast(getLocal, to: AnyObject.self), forKeyedSubscript: "__getVar" as NSString)
        ctx.setObject(unsafeBitCast(cacheGet, to: AnyObject.self), forKeyedSubscript: "__cacheGet" as NSString)
        ctx.setObject(unsafeBitCast(cachePut, to: AnyObject.self), forKeyedSubscript: "__cachePut" as NSString)
        ctx.setObject(unsafeBitCast(cacheDel, to: AnyObject.self), forKeyedSubscript: "__cacheDel" as NSString)
        ctx.setObject(unsafeBitCast(memGet, to: AnyObject.self), forKeyedSubscript: "__memGet" as NSString)
        ctx.setObject(unsafeBitCast(memPut, to: AnyObject.self), forKeyedSubscript: "__memPut" as NSString)
        ctx.setObject(unsafeBitCast(syncFetchFull, to: AnyObject.self), forKeyedSubscript: "__syncFetchFull" as NSString)
        ctx.setObject(unsafeBitCast(webViewBridge, to: AnyObject.self), forKeyedSubscript: "__webView" as NSString)
        ctx.setObject(unsafeBitCast(startBrowserBridge, to: AnyObject.self), forKeyedSubscript: "__startBrowser" as NSString)
        ctx.setObject(unsafeBitCast(getCookieFn, to: AnyObject.self), forKeyedSubscript: "__getCookie" as NSString)
        ctx.setObject(unsafeBitCast(setCookieFn, to: AnyObject.self), forKeyedSubscript: "__setCookie" as NSString)
        ctx.setObject(unsafeBitCast(removeCookieFn, to: AnyObject.self), forKeyedSubscript: "__removeCookie" as NSString)
        ctx.setObject(unsafeBitCast(setContentFn, to: AnyObject.self), forKeyedSubscript: "__setContent" as NSString)
        ctx.setObject(unsafeBitCast(evalRuleStrFn, to: AnyObject.self), forKeyedSubscript: "__evalRuleStr" as NSString)
        ctx.setObject(unsafeBitCast(evalRuleListFn, to: AnyObject.self), forKeyedSubscript: "__evalRuleList" as NSString)
        ctx.setObject(unsafeBitCast(evalElementsFn, to: AnyObject.self), forKeyedSubscript: "__evalElements" as NSString)
        ctx.setObject(unsafeBitCast(b64Enc, to: AnyObject.self), forKeyedSubscript: "__b64Enc" as NSString)
        ctx.setObject(unsafeBitCast(b64Dec, to: AnyObject.self), forKeyedSubscript: "__b64Dec" as NSString)
        ctx.setObject(unsafeBitCast(hexEnc, to: AnyObject.self), forKeyedSubscript: "__hexEnc" as NSString)
        ctx.setObject(unsafeBitCast(hexDec, to: AnyObject.self), forKeyedSubscript: "__hexDec" as NSString)
        ctx.setObject(unsafeBitCast(md5Fn, to: AnyObject.self), forKeyedSubscript: "__md5" as NSString)
        ctx.setObject(unsafeBitCast(sha1Fn, to: AnyObject.self), forKeyedSubscript: "__sha1" as NSString)
        ctx.setObject(unsafeBitCast(sha256Fn, to: AnyObject.self), forKeyedSubscript: "__sha256" as NSString)
        ctx.setObject(unsafeBitCast(hmacHexFn, to: AnyObject.self), forKeyedSubscript: "__hmacHex" as NSString)
        ctx.setObject(unsafeBitCast(hmacB64Fn, to: AnyObject.self), forKeyedSubscript: "__hmacB64" as NSString)
        ctx.setObject(unsafeBitCast(symCryptoFn, to: AnyObject.self), forKeyedSubscript: "__symCrypto" as NSString)
        ctx.setObject(unsafeBitCast(encUriFn, to: AnyObject.self), forKeyedSubscript: "__encUri" as NSString)
        ctx.setObject(unsafeBitCast(decUriFn, to: AnyObject.self), forKeyedSubscript: "__decUri" as NSString)
        ctx.setObject(unsafeBitCast(toUrlFn, to: AnyObject.self), forKeyedSubscript: "__toUrl" as NSString)
        ctx.setObject(unsafeBitCast(htmlFmtFn, to: AnyObject.self), forKeyedSubscript: "__htmlFmt" as NSString)
        ctx.setObject(unsafeBitCast(t2sFn, to: AnyObject.self), forKeyedSubscript: "__t2s" as NSString)
        ctx.setObject(unsafeBitCast(uuidFn, to: AnyObject.self), forKeyedSubscript: "__uuid" as NSString)

        ctx.evaluateScript(Self.bootstrapJS)

        // 加载书源自带的 jsLib 公共函数库
        if let jsLib = source.jsLib?.trimmingCharacters(in: .whitespacesAndNewlines),
           !jsLib.isEmpty, jsLib.count < 48_000, !jsLib.hasPrefix("{"), !jsLib.hasPrefix("http") {
            ctx.evaluateScript(jsLib)
        }

        let evaluated = ctx.evaluateScript(trimmed)
        if let ver = capturedVerification {
            return EvalOutcome(value: nil, verificationRequired: ver)
        }
        guard let out = evaluated, !out.isUndefined, !out.isNull else {
            return EvalOutcome(value: nil, verificationRequired: nil)
        }

        // JS Object / Array 自动通过 JSON.stringify 序列化，杜绝 "[object Object]"
        if out.isObject || out.isArray {
            ctx.setObject(out, forKeyedSubscript: "__lastOut" as NSString)
            if let strVal = ctx.evaluateScript("typeof __lastOut === 'string' ? __lastOut : JSON.stringify(__lastOut)"),
               !strVal.isUndefined, !strVal.isNull {
                let s = strVal.toString() ?? ""
                if s != "undefined" && s != "null" && s != "{}" {
                    return EvalOutcome(value: s, verificationRequired: nil)
                }
            }
        }
        let finalStr = out.toString() ?? ""
        return EvalOutcome(value: (finalStr == "undefined" || finalStr == "null") ? nil : finalStr, verificationRequired: nil)
    }

    // MARK: - 同步网络请求实现

    private func performSyncHttpFull(
        urlStr: String,
        baseUrl: String,
        method: String,
        bodyStr: String,
        headersJson: String,
        sourceHeaders: [String: String]
    ) -> [String: Any] {
        let (cleanUrl, opt) = BookSourceEngine.splitUrlAndOption(urlStr)
        let resolved = BookSourceEngine.resolveUrl(base: baseUrl, relative: cleanUrl)
        guard let url = URL(string: BookSourceEngine.normalizeUrl(resolved)) else {
            return ["body": "", "url": resolved, "code": 0, "headers": [:]]
        }

        var req = URLRequest(url: url)
        req.timeoutInterval = 11
        let finalMethod = ((opt?["method"] as? String) ?? method).uppercased()
        req.httpMethod = finalMethod == "POST" ? "POST" : "GET"
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")

        var mergedHeaders = sourceHeaders
        if !headersJson.isEmpty,
           let normJson = Self.jsObjectLiteralToJson(headersJson) ?? (headersJson.hasPrefix("{") ? headersJson : nil),
           let d = normJson.data(using: .utf8),
           let hObj = try? JSONSerialization.jsonObject(with: d) as? [String: Any] {
            for (k, v) in hObj { mergedHeaders[k] = "\(v)" }
        }
        if let optHeaders = opt?["headers"] as? [String: Any] {
            for (k, v) in optHeaders { mergedHeaders[k] = "\(v)" }
        }
        for (k, v) in mergedHeaders {
            if let safe = BookSourceEngine.sanitizeHeaderValue(v) {
                req.setValue(safe, forHTTPHeaderField: k)
            }
        }
        let effectiveBody: String = {
            if let s = opt?["body"] as? String { return s }
            if let bObj = opt?["body"], JSONSerialization.isValidJSONObject(bObj),
               let bd = try? JSONSerialization.data(withJSONObject: bObj) {
                return String(decoding: bd, as: UTF8.self)
            }
            return bodyStr
        }()
        if req.httpMethod == "POST" && !effectiveBody.isEmpty {
            let cs = (opt?["charset"] as? String) ?? "UTF-8"
            req.httpBody = BookSourceEngine.encodeStringData(effectiveBody, charset: cs)
            if req.value(forHTTPHeaderField: "Content-Type") == nil {
                req.setValue(
                    effectiveBody.trimmingCharacters(in: .whitespaces).hasPrefix("{")
                        ? "application/json; charset=UTF-8"
                        : "application/x-www-form-urlencoded; charset=\(cs)",
                    forHTTPHeaderField: "Content-Type"
                )
            }
        }

        let sem = DispatchSemaphore(value: 0)
        var resultText = ""
        var finalUrl = resolved
        var statusCode = 0
        var respHeaders: [String: String] = [:]

        let task = session.dataTask(with: req) { data, resp, _ in
            if let http = resp as? HTTPURLResponse {
                statusCode = http.statusCode
                for (k, v) in http.allHeaderFields { respHeaders["\(k)"] = "\(v)" }
            }
            if let u = resp?.url?.absoluteString { finalUrl = u }
            if let data, let resp {
                resultText = BookSourceEngine.decodeText(data, response: resp)
            }
            sem.signal()
        }
        task.resume()
        _ = sem.wait(timeout: .now() + 11.5)
        return ["body": resultText, "url": finalUrl, "code": statusCode, "headers": respHeaders]
    }

    // MARK: - 加密/编码辅助

    static func md5Hex(_ string: String) -> String {
        Insecure.MD5.hash(data: Data(string.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    private static func hexDecode(_ hex: String) -> String {
        let clean = hex.replacingOccurrences(of: "\\s+", with: "", options: .regularExpression)
        guard clean.count % 2 == 0 else { return "" }
        var data = Data(capacity: clean.count / 2)
        var idx = clean.startIndex
        while idx < clean.endIndex {
            let next = clean.index(idx, offsetBy: 2)
            if let b = UInt8(clean[idx..<next], radix: 16) { data.append(b) }
            idx = next
        }
        return String(decoding: data, as: UTF8.self)
    }

    private static func hmac(data: String, key: String, algorithm: String, asBase64: Bool) -> String {
        let low = algorithm.lowercased()
        let ccAlg: CCHmacAlgorithm
        let digestLen: Int
        if low.contains("sha256") { ccAlg = CCHmacAlgorithm(kCCHmacAlgSHA256); digestLen = Int(CC_SHA256_DIGEST_LENGTH) }
        else if low.contains("sha1") { ccAlg = CCHmacAlgorithm(kCCHmacAlgSHA1); digestLen = Int(CC_SHA1_DIGEST_LENGTH) }
        else if low.contains("sha512") { ccAlg = CCHmacAlgorithm(kCCHmacAlgSHA512); digestLen = Int(CC_SHA512_DIGEST_LENGTH) }
        else { ccAlg = CCHmacAlgorithm(kCCHmacAlgMD5); digestLen = Int(CC_MD5_DIGEST_LENGTH) }

        var mac = [UInt8](repeating: 0, count: digestLen)
        let kBytes = Array(key.utf8)
        let dBytes = Array(data.utf8)
        CCHmac(ccAlg, kBytes, kBytes.count, dBytes, dBytes.count, &mac)
        if asBase64 { return Data(mac).base64EncodedString() }
        return mac.map { String(format: "%02x", $0) }.joined()
    }

    private static func symmetricCrypt(input: String, transformation: String, key: String, iv: String, encrypt: Bool, outputHex: Bool) -> String {
        let upper = transformation.uppercased()
        let isDes = upper.hasPrefix("DES") && !upper.hasPrefix("DESEDE")
        let isEcb = upper.contains("ECB")
        let alg = isDes ? CCAlgorithm(kCCAlgorithmDES) : CCAlgorithm(kCCAlgorithmAES)
        let blockSize = isDes ? kCCBlockSizeDES : kCCBlockSizeAES128
        var opts: CCOptions = CCOptions(kCCOptionPKCS7Padding)
        if isEcb { opts |= CCOptions(kCCOptionECBMode) }

        var keyBytes = Array(key.utf8)
        let targetKeyLen: Int
        if isDes { targetKeyLen = kCCKeySizeDES }
        else if keyBytes.count <= 16 { targetKeyLen = kCCKeySizeAES128 }
        else if keyBytes.count <= 24 { targetKeyLen = kCCKeySizeAES192 }
        else { targetKeyLen = kCCKeySizeAES256 }
        if keyBytes.count < targetKeyLen { keyBytes.append(contentsOf: repeatElement(0, count: targetKeyLen - keyBytes.count)) }
        else if keyBytes.count > targetKeyLen { keyBytes = Array(keyBytes.prefix(targetKeyLen)) }

        var ivBytes = Array(iv.utf8)
        if ivBytes.count < blockSize { ivBytes.append(contentsOf: repeatElement(0, count: blockSize - ivBytes.count)) }
        else if ivBytes.count > blockSize { ivBytes = Array(ivBytes.prefix(blockSize)) }

        let inData: Data
        if encrypt {
            inData = Data(input.utf8)
        } else {
            let trimmed = input.trimmingCharacters(in: .whitespacesAndNewlines)
            let isHex = trimmed.count % 2 == 0 && trimmed.allSatisfy { $0.isHexDigit }
            if isHex {
                var d = Data(capacity: trimmed.count / 2)
                var idx = trimmed.startIndex
                while idx < trimmed.endIndex {
                    let nxt = trimmed.index(idx, offsetBy: 2)
                    if let b = UInt8(trimmed[idx..<nxt], radix: 16) { d.append(b) }
                    idx = nxt
                }
                inData = d
            } else {
                guard let d = Data(base64Encoded: trimmed, options: .ignoreUnknownCharacters) else { return "" }
                inData = d
            }
        }

        let outCap = inData.count + blockSize * 2
        var outBuf = [UInt8](repeating: 0, count: outCap)
        var outLen: size_t = 0
        let status: CCCryptorStatus = inData.withUnsafeBytes { inPtr in
            keyBytes.withUnsafeBytes { keyPtr in
                ivBytes.withUnsafeBytes { ivPtr in
                    CCCrypt(
                        CCOperation(encrypt ? kCCEncrypt : kCCDecrypt),
                        alg,
                        opts,
                        keyPtr.baseAddress, targetKeyLen,
                        isEcb ? nil : ivPtr.baseAddress,
                        inPtr.baseAddress, inData.count,
                        &outBuf, outCap, &outLen
                    )
                }
            }
        }
        guard status == kCCSuccess else { return "" }
        let resData = Data(outBuf.prefix(outLen))
        if encrypt {
            return outputHex ? resData.map { String(format: "%02x", $0) }.joined() : resData.base64EncodedString()
        }
        return String(decoding: resData, as: UTF8.self)
    }

    // MARK: - 完整 Legado 3.0 Bootstrap JS 环境

    private static let bootstrapJS = """
    var atob = function(s) { return __b64Dec(String(s || ''), 'UTF-8'); };
    var btoa = function(s) { return __b64Enc(String(s || '')); };
    var console = { log: function(){}, warn: function(){}, error: function(){} };
    if (!String.prototype.replaceAll) {
      String.prototype.replaceAll = function(s, r) {
        if (s instanceof RegExp) return this.replace(s, r);
        return this.split(String(s)).join(String(r));
      };
    }
    function __wrapResp(r) {
      var bodyText = (r && r.body) ? String(r.body) : '';
      var hdrs = (r && r.headers) ? r.headers : {};
      return {
        body: function() { return bodyText; },
        url: function() { return (r && r.url) ? String(r.url) : ''; },
        code: function() { return (r && r.code) ? Number(r.code) : 0; },
        headers: function() { return hdrs; },
        header: function(k) {
          var lk = String(k || '').toLowerCase();
          for (var prop in hdrs) { if (prop.toLowerCase() === lk) return String(hdrs[prop]); }
          return '';
        },
        raw: function() { return this; },
        toString: function() { return bodyText; }
      };
    }
    function __wrapElement(obj) {
      if (!obj) return null;
      return {
        text: function() { return String(obj.text || ''); },
        ownText: function() { return String(obj.ownText || ''); },
        html: function() { return String(obj.html || ''); },
        outerHtml: function() { return String(obj.outerHtml || ''); },
        tagName: function() { return String(obj.tagName || ''); },
        attr: function(k) { return (obj.attrs && obj.attrs[k]) ? String(obj.attrs[k]) : ''; },
        toString: function() { return String(obj.outerHtml || obj.text || ''); }
      };
    }
    var book = Object.assign({}, __bookInit, {
      putVariable: function(k, v) { return __putVar(String(k || ''), String(v == null ? '' : v)); },
      getVariable: function(k) { return __getVar(String(k || '')); },
      getCustomVariable: function() { return __getVar('custom'); },
      putCustomVariable: function(v) { __putVar('custom', String(v == null ? '' : v)); },
      setUseHtml: function() {}
    });
    var chapter = Object.assign({}, __chapterInit, {
      putVariable: function(k, v) { return __putVar('ch:' + String(k || ''), String(v == null ? '' : v)); },
      getVariable: function(k) { return __getVar('ch:' + String(k || '')) || __getVar(String(k || '')); }
    });
    var source = {
      bookSourceUrl: __sourceKey,
      bookSourceName: __sourceName,
      bookSourceGroup: __sourceGroup,
      bookSourceComment: __sourceComment,
      loginUrl: __sourceLoginUrl,
      header: __sourceHeader,
      getKey: function() { return __sourceKey; },
      getTag: function() { return __sourceName; },
      getVariable: function() { return __srcGetVar(); },
      setVariable: function(v) { __srcSetVar(String(v == null ? '' : v)); },
      put: function(k, v) { return __srcPutKv(String(k || ''), String(v == null ? '' : v)); },
      get: function(k) { return __srcGetKv(String(k || '')); },
      getLoginInfo: function() { return ''; },
      getLoginInfoMap: function() { return {}; },
      getLoginHeader: function() { return __srcGetLoginHeader(); },
      getLoginHeaderMap: function() {
        try { var s = __srcGetLoginHeader(); return s ? JSON.parse(s) : {}; } catch(e) { return {}; }
      },
      putLoginHeader: function(h) { __srcPutLoginHeader(String(h || '')); },
      removeLoginHeader: function() { __srcPutLoginHeader(''); },
      getHeaderMap: function() {
        try { return __sourceHeader ? JSON.parse(__sourceHeader) : {}; } catch(e) { return {}; }
      }
    };
    var cookie = {
      getCookie: function(u, key) {
        var all = __getCookie(u || baseUrl);
        if (!key) return all;
        var parts = all.split(';');
        for (var i = 0; i < parts.length; i++) {
          var kv = parts[i].trim().split('=');
          if (kv[0] === key) return kv.slice(1).join('=');
        }
        return '';
      },
      getKey: function(u, key) { return this.getCookie(u, key); },
      setCookie: function(u, ck) { __setCookie(String(u || baseUrl), String(ck || '')); },
      removeCookie: function(u) { __removeCookie(String(u || baseUrl)); }
    };
    var cache = {
      get: function(k) { var v = __cacheGet(String(k || '')); return v === undefined ? null : v; },
      put: function(k, v) { if (v == null) __cacheDel(String(k || '')); else __cachePut(String(k || ''), String(v)); },
      delete: function(k) { __cacheDel(String(k || '')); },
      getFromMemory: function(k) { var v = __memGet(String(k || '')); return v === undefined ? null : v; },
      putMemory: function(k, v) { if (v == null) __cacheDel(String(k || '')); else __memPut(String(k || ''), String(v)); },
      deleteMemory: function(k) { __cacheDel(String(k || '')); }
    };
    var java = {
      setContent: function(c) { __setContent(String(c == null ? '' : c)); return this; },
      getString: function(r, mOrIsUrl, isUrl) {
        var content = '';
        var urlFlag = false;
        if (typeof mOrIsUrl === 'boolean') urlFlag = mOrIsUrl;
        else if (mOrIsUrl !== undefined && mOrIsUrl !== null) { content = String(mOrIsUrl); urlFlag = !!isUrl; }
        var out = __evalRuleStr(String(r || ''), content);
        return (urlFlag && out) ? __toUrl(out, baseUrl) : out;
      },
      getStringList: function(r, mOrIsUrl, isUrl) {
        var content = '';
        var urlFlag = false;
        if (typeof mOrIsUrl === 'boolean') urlFlag = mOrIsUrl;
        else if (mOrIsUrl !== undefined && mOrIsUrl !== null) { content = String(mOrIsUrl); urlFlag = !!isUrl; }
        var arr = __evalRuleList(String(r || ''), content) || [];
        return urlFlag ? arr.map(function(x){ return __toUrl(String(x), baseUrl); }) : arr;
      },
      getElements: function(r) {
        var arr = __evalElements(String(r || '')) || [];
        return arr.map(__wrapElement);
      },
      getElement: function(r) { return this.getElements(r); },
      ajax: function(u) {
        var target = Array.isArray(u) ? (u[0] || '') : u;
        return __syncFetchFull(String(target || ''), 'GET', '', '').body || '';
      },
      ajaxAll: function(urls) {
        var arr = Array.isArray(urls) ? urls.slice(0, 6) : [urls];
        return arr.map(function(u){ return __wrapResp(__syncFetchFull(String(u || ''), 'GET', '', '')); });
      },
      connect: function(u, headers) {
        var h = headers ? (typeof headers === 'string' ? headers : JSON.stringify(headers)) : '';
        return __wrapResp(__syncFetchFull(String(u || ''), 'GET', '', h));
      },
      get: function(a, b) {
        if (arguments.length >= 2) {
          var h = b ? (typeof b === 'string' ? b : JSON.stringify(b)) : '';
          return __wrapResp(__syncFetchFull(String(a || ''), 'GET', '', h));
        }
        return __getVar(String(a || ''));
      },
      head: function(u, h) { return this.connect(u, h); },
      put: function(k, v) { return __putVar(String(k || ''), String(v == null ? '' : v)); },
      post: function(u, body, headers) {
        var h = headers ? (typeof headers === 'string' ? headers : JSON.stringify(headers)) : '';
        var b = (body && typeof body === 'object') ? JSON.stringify(body) : String(body == null ? '' : body);
        return __wrapResp(__syncFetchFull(String(u || ''), 'POST', b, h));
      },
      webView: function(html, u, js) {
        return __webView(String(html || ''), String(u || ''), String(js || ''));
      },
      startBrowserAwait: function(u, title) {
        __startBrowser(String(u || ''), String(title || ''));
        return __wrapResp({ body: '', url: String(u || ''), code: 0, headers: {} });
      },
      startBrowser: function(u, title) { this.startBrowserAwait(u, title); },
      getCookie: function(tag, k) { return cookie.getCookie(tag, k); },
      base64Encode: function(s) { return __b64Enc(String(s || '')); },
      base64Decode: function(s, cs) { return __b64Dec(String(s || ''), String(cs || 'UTF-8')); },
      hexEncodeToString: function(s) { return __hexEnc(String(s || '')); },
      hexDecodeToString: function(s) { return __hexDec(String(s || '')); },
      md5Encode: function(s) { return __md5(String(s || '')); },
      md5Encode16: function(s) { return __md5(String(s || '')).substring(8, 24); },
      sha1Encode: function(s) { return __sha1(String(s || '')); },
      sha256Encode: function(s) { return __sha256(String(s || '')); },
      hmacHex: function(d, k, alg) { return __hmacHex(String(d || ''), String(k || ''), String(alg || 'HmacSHA256')); },
      hmacBase64: function(d, k, alg) { return __hmacB64(String(d || ''), String(k || ''), String(alg || 'HmacSHA256')); },
      createSymmetricCrypto: function(trans, key, iv) {
        var t = String(trans || 'AES/ECB/PKCS5Padding');
        var k = String(key || '');
        var v = String(iv || '');
        return {
          decryptStr: function(d) { return __symCrypto(String(d || ''), t, k, v, false, false); },
          encryptBase64: function(d) { return __symCrypto(String(d || ''), t, k, v, true, false); },
          encryptHex: function(d) { return __symCrypto(String(d || ''), t, k, v, true, true); }
        };
      },
      aesDecodeToString: function(s, k, t, iv) { return __symCrypto(String(s || ''), String(t || 'AES/ECB/PKCS5Padding'), String(k || ''), String(iv || ''), false, false); },
      aesBase64DecodeToString: function(s, k, t, iv) { return __symCrypto(String(s || ''), String(t || 'AES/ECB/PKCS5Padding'), String(k || ''), String(iv || ''), false, false); },
      aesEncodeToBase64String: function(s, k, t, iv) { return __symCrypto(String(s || ''), String(t || 'AES/ECB/PKCS5Padding'), String(k || ''), String(iv || ''), true, false); },
      aesEncodeToString: function(s, k, t, iv) { return __symCrypto(String(s || ''), String(t || 'AES/ECB/PKCS5Padding'), String(k || ''), String(iv || ''), true, false); },
      desDecodeToString: function(s, k, t, iv) { return __symCrypto(String(s || ''), String(t || 'DES/ECB/PKCS5Padding'), String(k || ''), String(iv || ''), false, false); },
      encodeURI: function(s, cs) { return __encUri(String(s || ''), String(cs || 'UTF-8')); },
      decodeURI: function(s) { return __decUri(String(s || '')); },
      toURL: function(u, b) { return __toUrl(String(u || ''), String(b || '')); },
      htmlFormat: function(h) { return __htmlFmt(String(h || '')); },
      timeFormat: function(ts) {
        try { return new Date(Number(ts)).toISOString().replace('T', ' ').substring(0, 16); } catch(e) { return ''; }
      },
      timeFormatUTC: function(ts, fmt, sh) {
        try {
          var d = new Date(Number(ts) + (Number(sh || 0) * 3600000));
          return d.toISOString().replace('T', ' ').substring(0, 19);
        } catch(e) { return ''; }
      },
      randomUUID: function() { return __uuid(); },
      androidId: function() { return 'archive_ios_' + __md5(__sourceKey).substring(0, 12); },
      getWebViewUA: function() { return __defaultUA; },
      t2s: function(s) { return __t2s(String(s || '')); },
      s2t: function(s) { return String(s || ''); },
      log: function(m) { return m; },
      logType: function() {},
      toast: function() {},
      longToast: function() {},
      reGetBook: function() {},
      refreshTocUrl: function() {}
    };
    """
}
