import CommonCrypto
import CryptoKit
import Foundation
import JavaScriptCore
import SwiftSoup

/// 图书馆 iOS 原生 TVBox JS（DrPy2 / CatVodJS）+ Mangayomi JS 影视扩展运行时
/// - 基于 Apple 原生 JavaScriptCore，在专用并发队列执行（绝不阻塞 Swift Concurrency 协作线程池）；
/// - 内置完整桥接：`req()`/`fetch()`/`request()`、`pdfh()`/`pdfa()`/`pd()`（基于 SwiftSoup）、`CryptoJS`（AES/MD5/SHA1/SHA256/Base64/Hex）、`local` 存储、`Client` & `Document`（Mangayomi SDK）。
final class TvBoxJSRuntime {
    static let shared = TvBoxJSRuntime()

    private let jsQueue = DispatchQueue(label: "com.sujuan.archive.tvboxjs", qos: .userInitiated, attributes: .concurrent)
    private let lock = NSLock()
    private var scriptCache: [String: String] = [:]
    private var kvStore: [String: String] = [:]

    private let tlsDelegate = LenientTLSDelegate()
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 14
        cfg.timeoutIntervalForResource = 24
        cfg.httpCookieStorage = HTTPCookieStorage.shared
        return URLSession(configuration: cfg, delegate: tlsDelegate, delegateQueue: nil)
    }()

    // MARK: - 脚本拉取与缓存

    func fetchScript(urlString: String) async -> String? {
        lock.lock()
        if let hit = scriptCache[urlString] {
            lock.unlock()
            return hit
        }
        lock.unlock()

        for cand in VideoSourceEngine.expandCdnMirrors(urlString) {
            guard let u = URL(string: BookSourceEngine.normalizeUrl(cand)) else { continue }
            var req = URLRequest(url: u)
            req.timeoutInterval = 12
            req.setValue("okhttp/3.15", forHTTPHeaderField: "User-Agent")
            if let (data, resp) = try? await session.data(for: req),
               let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) {
                let text = String(decoding: data, as: UTF8.self)
                if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    lock.lock()
                    scriptCache[urlString] = text
                    lock.unlock()
                    return text
                }
            }
        }
        return nil
    }

    // MARK: - 通用 DrPy2 规则对象 / CatVodJS 入口执行

    func runTvBoxJsAction(
        source: VideoSource,
        action: String, // "home" | "category" | "detail" | "search" | "play"
        arg1: String = "",
        arg2: String = "1",
        arg3: String = ""
    ) async -> String? {
        let apiUrl = source.apiUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        let extRaw = source.extSpec?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""

        // 若是 drpy2.min.js + ext 为 .js 规则文件，直接加载 ext 里的 `var rule = {...}` 执行原生 DrPy2 规则解析器！
        if apiUrl.lowercased().contains("drpy") && extRaw.hasPrefix("http") && extRaw.lowercased().contains(".js") {
            if let ruleJs = await fetchScript(urlString: extRaw) {
                return await runDrPyRule(ruleJs: ruleJs, source: source, action: action, arg1: arg1, arg2: arg2, arg3: arg3)
            }
        }

        // 否则按 CatVodJS / 通用导出模块加载 apiUrl 脚本
        guard let scriptText = await fetchScript(urlString: apiUrl) else { return nil }
        return await withCheckedContinuation { cont in
            jsQueue.async {
                let out = self.executeCatVodModuleSync(
                    script: scriptText,
                    ext: extRaw,
                    action: action,
                    arg1: arg1,
                    arg2: arg2,
                    arg3: arg3
                )
                cont.resume(returning: out)
            }
        }
    }

    // MARK: - Mangayomi JS (MProvider) 入口执行

    func runMangayomiAction(
        source: VideoSource,
        method: String, // "getPopular" | "getLatestUpdates" | "search" | "getDetail" | "getVideoList"
        arg1: String = "",
        page: Int = 1
    ) async -> String? {
        let scriptUrl = source.apiUrl.hasPrefix("http") ? source.apiUrl : (source.extSpec ?? "")
        guard let scriptText = await fetchScript(urlString: scriptUrl) else { return nil }
        return await withCheckedContinuation { cont in
            jsQueue.async {
                let out = self.executeMangayomiSync(
                    script: scriptText,
                    source: source,
                    method: method,
                    arg1: arg1,
                    page: page
                )
                cont.resume(returning: out)
            }
        }
    }

    // MARK: - DrPy2 轻量规则执行（覆盖 斗鱼直播.js / 兔小贝.js / 社区 DrPy2 规则站）

    private func runDrPyRule(
        ruleJs: String,
        source: VideoSource,
        action: String,
        arg1: String,
        arg2: String,
        arg3: String
    ) async -> String? {
        await withCheckedContinuation { cont in
            jsQueue.async {
                guard let ctx = self.makeContext(baseUrl: source.baseUrl) else {
                    cont.resume(returning: nil)
                    return
                }
                ctx.evaluateScript(ruleJs)
                guard let ruleObj = ctx.objectForKeyedSubscript("rule"), !ruleObj.isUndefined else {
                    cont.resume(returning: nil)
                    return
                }
                let host = (ruleObj.forProperty("host")?.toString() ?? "").trimmingCharacters(in: CharacterSet(charactersIn: "/"))
                let classNames = (ruleObj.forProperty("class_name")?.toString() ?? "").components(separatedBy: "&").filter { !$0.isEmpty }
                let classUrls = (ruleObj.forProperty("class_url")?.toString() ?? "").components(separatedBy: "&").filter { !$0.isEmpty }
                let urlTmpl = ruleObj.forProperty("url")?.toString() ?? ""
                let searchUrlTmpl = ruleObj.forProperty("searchUrl")?.toString() ?? ""

                var cats: [[String: String]] = []
                for (i, n) in classNames.enumerated() {
                    let cid = i < classUrls.count ? classUrls[i] : n
                    cats.append(["type_id": cid, "type_name": n])
                }

                if action == "home" {
                    let firstId = cats.first?["type_id"] ?? ""
                    let target = self.expandDrPyUrl(host: host, tmpl: urlTmpl, tid: firstId, page: "1")
                    let list = self.parseDrPyList(ctx: ctx, ruleObj: ruleObj, targetUrl: target, host: host, isSearch: false)
                    let payload: [String: Any] = ["class": cats, "list": list]
                    cont.resume(returning: Self.jsonString(payload))
                    return
                }
                if action == "category" {
                    let target = self.expandDrPyUrl(host: host, tmpl: urlTmpl, tid: arg1, page: arg2)
                    let list = self.parseDrPyList(ctx: ctx, ruleObj: ruleObj, targetUrl: target, host: host, isSearch: false)
                    cont.resume(returning: Self.jsonString(["class": cats, "list": list]))
                    return
                }
                if action == "search" {
                    let enc = BookSourceEngine.percentEncode(arg1, charset: "UTF-8")
                    let rawS = searchUrlTmpl.replacingOccurrences(of: "**", with: enc).replacingOccurrences(of: "fypage", with: arg2)
                    let target = rawS.hasPrefix("http") ? rawS : "\(host)\(rawS.hasPrefix("/") ? "" : "/")\(rawS)"
                    let list = self.parseDrPyList(ctx: ctx, ruleObj: ruleObj, targetUrl: target, host: host, isSearch: true)
                    cont.resume(returning: Self.jsonString(["list": list]))
                    return
                }
                if action == "detail" {
                    let detailUrl = arg1.hasPrefix("http") ? arg1 : BookSourceEngine.resolveUrl(base: host + "/", relative: arg1)
                    let payload: [String: Any] = [
                        "list": [[
                            "vod_id": detailUrl,
                            "vod_name": arg2.isEmpty ? "正片" : arg2,
                            "vod_play_from": source.name,
                            "vod_play_url": "立即播放$\(detailUrl)"
                        ]]
                    ]
                    cont.resume(returning: Self.jsonString(payload))
                    return
                }
                if action == "play" {
                    cont.resume(returning: Self.jsonString(["parse": 1, "url": arg2]))
                    return
                }
                cont.resume(returning: nil)
            }
        }
    }

    private func expandDrPyUrl(host: String, tmpl: String, tid: String, page: String) -> String {
        let filled = tmpl
            .replacingOccurrences(of: "fyclass", with: tid)
            .replacingOccurrences(of: "fypage", with: page)
        if filled.hasPrefix("http") { return filled }
        return "\(host)\(filled.hasPrefix("/") ? "" : "/")\(filled)"
    }

    private func parseDrPyList(ctx: JSContext, ruleObj: JSValue, targetUrl: String, host: String, isSearch: Bool) -> [[String: Any]] {
        let html = self.syncHttpRequest(urlStr: targetUrl, method: "GET", body: "", headers: ["Referer": host + "/"]).content
        guard !html.isEmpty else { return [] }
        let propKey = isSearch ? "搜索" : "一级"
        let ruleStr = (ruleObj.forProperty(propKey)?.toString() ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if ruleStr.hasPrefix("js:") {
            let jsCode = String(ruleStr.dropFirst(3))
            ctx.setObject(html, forKeyedSubscript: "input" as NSString)
            ctx.setObject(html, forKeyedSubscript: "MY_URL" as NSString)
            ctx.setObject(host, forKeyedSubscript: "HOST" as NSString)
            let wrapped = """
            (function(){
              var d = [];
              var setResult = function(arr){ d = arr; };
              \(jsCode)
              return JSON.stringify(d);
            })();
            """
            if let out = ctx.evaluateScript(wrapped)?.toString(),
               let data = out.data(using: .utf8),
               let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] {
                return arr.compactMap { item in
                    let title = "\(item["title"] ?? item["vod_name"] ?? "")"
                    let url = "\(item["url"] ?? item["vod_id"] ?? "")"
                    guard !title.isEmpty && !url.isEmpty else { return nil }
                    return [
                        "vod_id": url,
                        "vod_name": title,
                        "vod_pic": "\(item["pic_url"] ?? item["img"] ?? item["vod_pic"] ?? "")",
                        "vod_remarks": "\(item["desc"] ?? item["vod_remarks"] ?? "")"
                    ]
                }
            }
            return []
        }

        // 标准分号分隔 DrPy 规则: 列表;标题;图片;副标;链接
        let segs = ruleStr.components(separatedBy: ";")
        guard segs.count >= 5, let doc = try? SwiftSoup.parse(html, targetUrl) else { return [] }
        let nodes = Self.selectCssElements(doc, rule: segs[0])
        return nodes.compactMap { el in
            let title = Self.extractDrPyField(el, rule: segs[1], baseUrl: targetUrl)
            let pic = Self.extractDrPyField(el, rule: segs[2], baseUrl: targetUrl)
            let desc = Self.extractDrPyField(el, rule: segs[3], baseUrl: targetUrl)
            let link = Self.extractDrPyField(el, rule: segs[4], baseUrl: targetUrl)
            guard !title.isEmpty && !link.isEmpty else { return nil }
            return [
                "vod_id": BookSourceEngine.resolveUrl(base: targetUrl, relative: link),
                "vod_name": title,
                "vod_pic": pic.isEmpty ? "" : BookSourceEngine.resolveUrl(base: targetUrl, relative: pic),
                "vod_remarks": desc
            ]
        }
    }

    // MARK: - CatVodJS 模块执行

    private func executeCatVodModuleSync(
        script: String,
        ext: String,
        action: String,
        arg1: String,
        arg2: String,
        arg3: String
    ) -> String? {
        guard let ctx = makeContext(baseUrl: "") else { return nil }
        let transpiled = Self.transpileEsModule(script)
        ctx.evaluateScript(transpiled)

        // 查找导出对象：__exportDefault 或 __jsEvalReturn()
        let runner = """
        (function() {
          var mod = (typeof __exportDefault !== 'undefined' && __exportDefault) ? __exportDefault : null;
          if (!mod && typeof __jsEvalReturn === 'function') {
            try { mod = __jsEvalReturn(); } catch(e) {}
          }
          if (!mod) return '';
          var extVal = \(Self.jsQuote(ext));
          try {
            if (typeof mod.init === 'function') {
              mod.init({ stype: 3, skey: 'ios', ext: extVal });
            }
          } catch(e) {}
          var res = null;
          try {
            var act = \(Self.jsQuote(action));
            var a1 = \(Self.jsQuote(arg1));
            var a2 = \(Self.jsQuote(arg2));
            var a3 = \(Self.jsQuote(arg3));
            if (act === 'home' && typeof mod.home === 'function') {
              res = mod.home(true);
            } else if (act === 'category' && typeof mod.category === 'function') {
              res = mod.category(a1, Number(a2) || 1, false, {});
            } else if (act === 'detail' && typeof mod.detail === 'function') {
              res = mod.detail(a1);
            } else if (act === 'search' && typeof mod.search === 'function') {
              res = mod.search(a1, false, Number(a2) || 1);
            } else if (act === 'play' && typeof mod.play === 'function') {
              res = mod.play(a1, a2, []);
            }
          } catch(e) { return ''; }
          if (res === null || res === undefined) return '';
          if (typeof res === 'string') return res;
          try { return JSON.stringify(res); } catch(e) { return String(res); }
        })();
        """
        guard let out = ctx.evaluateScript(runner), !out.isUndefined, !out.isNull else { return nil }
        let s = out.toString() ?? ""
        return s.isEmpty ? nil : s
    }

    // MARK: - Mangayomi JS (MProvider) 执行

    private func executeMangayomiSync(
        script: String,
        source: VideoSource,
        method: String,
        arg1: String,
        page: Int
    ) -> String? {
        guard let ctx = makeContext(baseUrl: source.baseUrl) else { return nil }
        ctx.evaluateScript(Self.mangayomiSdkJS)
        ctx.evaluateScript(Self.transpileEsModule(script))
        let runner = """
        (function() {
          try {
            var cls = (typeof DefaultExtension !== 'undefined') ? DefaultExtension : null;
            if (!cls) return '';
            var inst = new cls();
            inst.source = {
              name: \(Self.jsQuote(source.name)),
              baseUrl: \(Self.jsQuote(source.baseUrl)),
              apiUrl: \(Self.jsQuote(source.apiUrl)),
              lang: 'zh'
            };
            var fn = inst[\(Self.jsQuote(method))];
            if (typeof fn !== 'function') return '';
            var res;
            var m = \(Self.jsQuote(method));
            if (m === 'getPopular' || m === 'getLatestUpdates') res = fn.call(inst, \(page));
            else if (m === 'search') res = fn.call(inst, \(Self.jsQuote(arg1)), \(page), []);
            else res = fn.call(inst, \(Self.jsQuote(arg1)));
            if (res && typeof res.then === 'function') return '';
            return typeof res === 'string' ? res : JSON.stringify(res || {});
          } catch(e) { return ''; }
        })();
        """
        guard let out = ctx.evaluateScript(runner), !out.isUndefined, !out.isNull else { return nil }
        let s = out.toString() ?? ""
        return s.isEmpty ? nil : s
    }

    // MARK: - JSContext 沙箱与原生桥接

    private func makeContext(baseUrl: String) -> JSContext? {
        guard let ctx = JSContext() else { return nil }
        ctx.exceptionHandler = { _, _ in }

        let reqBridge: @convention(block) (String, String) -> [String: Any] = { [weak self] urlStr, optJson in
            guard let self else { return ["content": "", "code": 0, "headers": [:]] }
            var method = "GET"
            var body = ""
            var headers: [String: String] = [:]
            if let d = optJson.data(using: .utf8),
               let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any] {
                if let m = obj["method"] as? String { method = m.uppercased() }
                if let b = obj["body"] as? String { body = b }
                else if let dObj = obj["data"] {
                    if let s = dObj as? String { body = s }
                    else if JSONSerialization.isValidJSONObject(dObj),
                            let bd = try? JSONSerialization.data(withJSONObject: dObj) {
                        body = String(decoding: bd, as: UTF8.self)
                    }
                }
                if let hObj = obj["headers"] as? [String: Any] {
                    for (k, v) in hObj { headers[k] = "\(v)" }
                }
            }
            let r = self.syncHttpRequest(urlStr: urlStr, method: method, body: body, headers: headers)
            return ["content": r.content, "body": r.content, "code": r.code, "statusCode": r.code, "headers": r.headers]
        }

        let pdfhBridge: @convention(block) (String, String) -> String = { html, rule in
            guard let doc = try? SwiftSoup.parse(html) else { return "" }
            return Self.extractDrPyField(doc, rule: rule, baseUrl: baseUrl)
        }
        let pdfaBridge: @convention(block) (String, String) -> [String] = { html, rule in
            guard let doc = try? SwiftSoup.parse(html) else { return [] }
            return Self.selectCssElements(doc, rule: rule).compactMap { try? $0.outerHtml() }
        }
        let md5Bridge: @convention(block) (String) -> String = { s in
            Insecure.MD5.hash(data: Data(s.utf8)).map { String(format: "%02x", $0) }.joined()
        }
        let sha1Bridge: @convention(block) (String) -> String = { s in
            Insecure.SHA1.hash(data: Data(s.utf8)).map { String(format: "%02x", $0) }.joined()
        }
        let sha256Bridge: @convention(block) (String) -> String = { s in
            SHA256.hash(data: Data(s.utf8)).map { String(format: "%02x", $0) }.joined()
        }
        let b64Enc: @convention(block) (String) -> String = { Data($0.utf8).base64EncodedString() }
        let b64Dec: @convention(block) (String) -> String = { s in
            Data(base64Encoded: s.trimmingCharacters(in: .whitespacesAndNewlines), options: .ignoreUnknownCharacters)
                .map { String(decoding: $0, as: UTF8.self) } ?? ""
        }
        let aesDec: @convention(block) (String, String, String) -> String = { cipher, key, iv in
            VideoSourceEngine.aesCbcDecryptBase64(cipher, key: key, iv: iv) ?? ""
        }
        let aesEnc: @convention(block) (String, String, String) -> String = { plain, key, iv in
            VideoSourceEngine.aesCbcEncryptToBase64(plain, key: key, iv: iv) ?? ""
        }
        let kvGet: @convention(block) (String, String) -> String = { [weak self] ns, k in
            guard let self else { return "" }
            self.lock.lock()
            defer { self.lock.unlock() }
            return self.kvStore["\(ns):\(k)"] ?? ""
        }
        let kvSet: @convention(block) (String, String, String) -> Void = { [weak self] ns, k, v in
            guard let self else { return }
            self.lock.lock()
            defer { self.lock.unlock() }
            self.kvStore["\(ns):\(k)"] = v
        }

        ctx.setObject(unsafeBitCast(reqBridge, to: AnyObject.self), forKeyedSubscript: "__nativeReq" as NSString)
        ctx.setObject(unsafeBitCast(pdfhBridge, to: AnyObject.self), forKeyedSubscript: "__nativePdfh" as NSString)
        ctx.setObject(unsafeBitCast(pdfaBridge, to: AnyObject.self), forKeyedSubscript: "__nativePdfa" as NSString)
        ctx.setObject(unsafeBitCast(md5Bridge, to: AnyObject.self), forKeyedSubscript: "__nativeMd5" as NSString)
        ctx.setObject(unsafeBitCast(sha1Bridge, to: AnyObject.self), forKeyedSubscript: "__nativeSha1" as NSString)
        ctx.setObject(unsafeBitCast(sha256Bridge, to: AnyObject.self), forKeyedSubscript: "__nativeSha256" as NSString)
        ctx.setObject(unsafeBitCast(b64Enc, to: AnyObject.self), forKeyedSubscript: "__nativeB64Enc" as NSString)
        ctx.setObject(unsafeBitCast(b64Dec, to: AnyObject.self), forKeyedSubscript: "__nativeB64Dec" as NSString)
        ctx.setObject(unsafeBitCast(aesDec, to: AnyObject.self), forKeyedSubscript: "__nativeAesDec" as NSString)
        ctx.setObject(unsafeBitCast(aesEnc, to: AnyObject.self), forKeyedSubscript: "__nativeAesEnc" as NSString)
        ctx.setObject(unsafeBitCast(kvGet, to: AnyObject.self), forKeyedSubscript: "__nativeKvGet" as NSString)
        ctx.setObject(unsafeBitCast(kvSet, to: AnyObject.self), forKeyedSubscript: "__nativeKvSet" as NSString)

        ctx.evaluateScript(Self.tvboxHostPolyfillJS)
        return ctx
    }

    private func syncHttpRequest(urlStr: String, method: String, body: String, headers: [String: String]) -> (content: String, code: Int, headers: [String: String]) {
        guard let url = URL(string: BookSourceEngine.normalizeUrl(urlStr)) else { return ("", 0, [:]) }
        var req = URLRequest(url: url)
        req.timeoutInterval = 12
        req.httpMethod = method
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        for (k, v) in headers {
            if let safe = BookSourceEngine.sanitizeHeaderValue(v) {
                req.setValue(safe, forHTTPHeaderField: k)
            }
        }
        if method == "POST" && !body.isEmpty {
            req.httpBody = body.data(using: .utf8)
            if req.value(forHTTPHeaderField: "Content-Type") == nil {
                req.setValue(body.trimmingCharacters(in: .whitespaces).hasPrefix("{") ? "application/json" : "application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
            }
        }
        let sem = DispatchSemaphore(value: 0)
        var outBody = ""
        var outCode = 0
        var outHeaders: [String: String] = [:]
        session.dataTask(with: req) { data, resp, _ in
            if let http = resp as? HTTPURLResponse {
                outCode = http.statusCode
                for (k, v) in http.allHeaderFields { outHeaders["\(k)"] = "\(v)" }
            }
            if let data, let resp {
                outBody = BookSourceEngine.decodeText(data, response: resp)
            }
            sem.signal()
        }.resume()
        _ = sem.wait(timeout: .now() + 12.5)
        return (outBody, outCode, outHeaders)
    }

    // MARK: - 静态解析与 Polyfill 模板

    private static func selectCssElements(_ root: Element, rule: String) -> [Element] {
        let clean = rule.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return [] }
        let parts = clean.components(separatedBy: "&&").map { $0.trimmingCharacters(in: .whitespaces) }
        var current = [root]
        for step in parts where !step.isEmpty {
            var next: [Element] = []
            for el in current {
                if let matched = try? el.select(step).array() {
                    next.append(contentsOf: matched)
                }
            }
            current = next
            if current.isEmpty { break }
        }
        return current
    }

    private static func extractDrPyField(_ root: Element, rule: String, baseUrl: String) -> String {
        let clean = rule.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return "" }
        let segs = clean.components(separatedBy: "&&")
        guard let last = segs.last else { return "" }
        let knownAttr = ["Text", "text", "Html", "html", "href", "src", "data-original", "data-src", "title", "alt"]
        let attr: String
        let selSegs: [String]
        if knownAttr.contains(last) {
            attr = last
            selSegs = Array(segs.dropLast())
        } else {
            attr = "Text"
            selSegs = segs
        }
        let targetEl: Element
        if selSegs.isEmpty {
            targetEl = root
        } else {
            guard let first = selectCssElements(root, rule: selSegs.joined(separator: "&&")).first else { return "" }
            targetEl = first
        }
        switch attr.lowercased() {
        case "text": return ((try? targetEl.text()) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        case "html": return (try? targetEl.html()) ?? ""
        default:
            let val = ((try? targetEl.attr(attr)) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if attr == "href" || attr == "src" || attr.hasPrefix("data-") {
                return val.isEmpty ? "" : BookSourceEngine.resolveUrl(base: baseUrl, relative: val)
            }
            return val
        }
    }

    private static func transpileEsModule(_ code: String) -> String {
        var out = code
        // 剥离 `import ... from '...'`（宿主已提供全局 req / CryptoJS / pdfh 等）
        if let importReg = try? NSRegularExpression(pattern: #"(?m)^\s*import\s+[\s\S]*?from\s+['"][^'"]+['"]\s*;?"#) {
            out = importReg.stringByReplacingMatches(in: out, range: NSRange(out.startIndex..., in: out), withTemplate: "")
        }
        // 将 `export default ...` 转为 `var __exportDefault = ...`
        if let expReg = try? NSRegularExpression(pattern: #"\bexport\s+default\s+"#) {
            out = expReg.stringByReplacingMatches(in: out, range: NSRange(out.startIndex..., in: out), withTemplate: "var __exportDefault = ")
        }
        if let expFnReg = try? NSRegularExpression(pattern: #"\bexport\s+function\s+"#) {
            out = expFnReg.stringByReplacingMatches(in: out, range: NSRange(out.startIndex..., in: out), withTemplate: "function ")
        }
        return out
    }

    private static func jsQuote(_ s: String) -> String {
        if let d = try? JSONSerialization.data(withJSONObject: [s]),
           let arrStr = String(data: d, encoding: .utf8),
           arrStr.count >= 2 {
            return String(arrStr.dropFirst().dropLast())
        }
        return "\"\""
    }

    private static func jsonString(_ obj: Any) -> String? {
        guard JSONSerialization.isValidJSONObject(obj),
              let d = try? JSONSerialization.data(withJSONObject: obj) else { return nil }
        return String(decoding: d, as: UTF8.self)
    }

    private static let tvboxHostPolyfillJS = """
    var console = { log: function(){}, warn: function(){}, error: function(){} };
    var atob = function(s) { return __nativeB64Dec(String(s || '')); };
    var btoa = function(s) { return __nativeB64Enc(String(s || '')); };
    function req(url, opt) {
      var optStr = opt ? JSON.stringify(opt) : '{}';
      return __nativeReq(String(url || ''), optStr);
    }
    function request(url, opt) { return req(url, opt).content || ''; }
    function fetch(url, opt) { return req(url, opt).content || ''; }
    function pdfh(html, rule) { return __nativePdfh(String(html || ''), String(rule || '')); }
    function pdfa(html, rule) { return __nativePdfa(String(html || ''), String(rule || '')); }
    function pd(html, rule, base) { return pdfh(html, rule); }
    var jsp = { pdfh: pdfh, pdfa: pdfa, pd: pd };
    var local = {
      get: function(ns, k) { return __nativeKvGet(String(ns || ''), String(k || '')); },
      set: function(ns, k, v) { __nativeKvSet(String(ns || ''), String(k || ''), String(v == null ? '' : v)); }
    };
    var CryptoJS = {
      MD5: function(s) { var h = __nativeMd5(String(s || '')); return { toString: function(){ return h; } }; },
      SHA1: function(s) { var h = __nativeSha1(String(s || '')); return { toString: function(){ return h; } }; },
      SHA256: function(s) { var h = __nativeSha256(String(s || '')); return { toString: function(){ return h; } }; },
      enc: {
        Utf8: { parse: function(s){ return String(s || ''); }, stringify: function(s){ return String(s || ''); } },
        Base64: { parse: function(s){ return __nativeB64Dec(String(s || '')); }, stringify: function(s){ return __nativeB64Enc(String(s || '')); } },
        Hex: { parse: function(s){ return String(s || ''); }, stringify: function(s){ return String(s || ''); } }
      },
      mode: { CBC: 'CBC', ECB: 'ECB' },
      pad: { Pkcs7: 'Pkcs7', ZeroPadding: 'Zero' },
      AES: {
        decrypt: function(cipher, key, cfg) {
          var c = typeof cipher === 'string' ? cipher : String(cipher || '');
          var iv = (cfg && cfg.iv) ? String(cfg.iv) : String(key || '');
          var p = __nativeAesDec(c, String(key || ''), iv);
          return { toString: function(){ return p; } };
        },
        encrypt: function(plain, key, cfg) {
          var iv = (cfg && cfg.iv) ? String(cfg.iv) : String(key || '');
          var c = __nativeAesEnc(String(plain || ''), String(key || ''), iv);
          return { toString: function(){ return c; } };
        }
      }
    };
    if (!String.prototype.substringBefore) {
      String.prototype.substringBefore = function(d, m) { var i = this.indexOf(d); return i === -1 ? (m !== undefined ? m : String(this)) : this.slice(0, i); };
      String.prototype.substringAfter = function(d, m) { var i = this.indexOf(d); return i === -1 ? (m !== undefined ? m : String(this)) : this.slice(i + d.length); };
      String.prototype.substringBeforeLast = function(d, m) { var i = this.lastIndexOf(d); return i === -1 ? (m !== undefined ? m : String(this)) : this.slice(0, i); };
      String.prototype.substringAfterLast = function(d, m) { var i = this.lastIndexOf(d); return i === -1 ? (m !== undefined ? m : String(this)) : this.slice(i + d.length); };
    }
    """

    private static let mangayomiSdkJS = """
    function MProvider() {}
    function Client() {}
    Client.prototype.get = function(url, headers) { return __nativeReq(String(url || ''), JSON.stringify({ method: 'GET', headers: headers || {} })); };
    Client.prototype.post = function(url, headers, body) { return __nativeReq(String(url || ''), JSON.stringify({ method: 'POST', headers: headers || {}, body: body || '' })); };
    function Document(html) { this._html = String(html || ''); }
    Document.prototype.select = function(css) { return __nativePdfa(this._html, css).map(function(h){ return new Document(h); }); };
    Document.prototype.selectFirst = function(css) { var a = this.select(css); return a.length ? a[0] : null; };
    Document.prototype.text = function() { return __nativePdfh(this._html, 'Text'); };
    Document.prototype.attr = function(k) { return __nativePdfh(this._html, k); };
    Document.prototype.getHref = function() { return __nativePdfh(this._html, 'href'); };
    Document.prototype.getSrc = function() { return __nativePdfh(this._html, 'src'); };
    """
}
