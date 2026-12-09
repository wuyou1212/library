import CryptoKit
import Foundation
import JavaScriptCore

/// Legado JavaScript 规则执行沙箱（基于苹果系统原生 JavaScriptCore）
/// 兼容 `<js>...</js>`、`@js:` 以及 `{{js}}` 模板，提供 `java.ajax`、`java.post`、`java.base64Decode/Encode`、`java.md5Encode`、`java.encodeURI`、`java.get/put`、`source`、`cookie` 等完整桥接。
final class LegadoJSRuntime {
    private static let variableLock = NSLock()
    private static var sourceVariables: [String: String] = [:]

    private final class LocalVarBox {
        var map: [String: String] = [:]
    }

    private let session: URLSession

    init(session: URLSession) {
        self.session = session
    }

    func eval(
        script: String,
        result: Any?,
        baseUrl: String,
        source: LegadoBookSource,
        key: String = "",
        page: Int = 1,
        book: BookItem? = nil,
        ruleEvaluator: ((String) -> String)? = nil
    ) -> String? {
        guard let ctx = JSContext() else { return nil }
        ctx.exceptionHandler = { _, _ in }

        let localVars = LocalVarBox()

        // 注入常用全局变量
        ctx.setObject(result ?? "", forKeyedSubscript: "result" as NSString)
        ctx.setObject(baseUrl, forKeyedSubscript: "baseUrl" as NSString)
        ctx.setObject(key, forKeyedSubscript: "key" as NSString)
        ctx.setObject(page, forKeyedSubscript: "page" as NSString)

        // 注入 book 对象
        let bookDict: [String: Any] = [
            "name": book?.title ?? "",
            "author": book?.author ?? "",
            "bookUrl": book?.bookUrl ?? "",
            "tocUrl": book?.tocUrl ?? "",
            "coverUrl": book?.coverUrl ?? "",
            "intro": book?.description ?? ""
        ]
        ctx.setObject(bookDict, forKeyedSubscript: "book" as NSString)

        // 注入 source 桥接方法
        let sourceKey = source.bookSourceUrl
        let getVar: @convention(block) () -> String = {
            Self.variableLock.lock()
            defer { Self.variableLock.unlock() }
            return Self.sourceVariables[sourceKey] ?? ""
        }
        let setVar: @convention(block) (String) -> Void = { val in
            Self.variableLock.lock()
            defer { Self.variableLock.unlock() }
            Self.sourceVariables[sourceKey] = val
        }
        ctx.setObject(sourceKey, forKeyedSubscript: "__sourceKey" as NSString)
        ctx.setObject(source.bookSourceName, forKeyedSubscript: "__sourceName" as NSString)
        ctx.setObject(unsafeBitCast(getVar, to: AnyObject.self), forKeyedSubscript: "__srcGetVar" as NSString)
        ctx.setObject(unsafeBitCast(setVar, to: AnyObject.self), forKeyedSubscript: "__srcSetVar" as NSString)

        // 注入同步 HTTP 请求能力（java.ajax / java.post / java.connect）
        let syncFetch: @convention(block) (String, String, String, String) -> String = { [weak self] urlStr, method, bodyStr, headersJson in
            guard let self else { return "" }
            return self.performSyncHttp(
                urlStr: urlStr,
                baseUrl: baseUrl,
                method: method,
                bodyStr: bodyStr,
                headersJson: headersJson,
                sourceHeaders: BookSourceEngine.parseHeaderMap(source.header)
            )
        }

        let b64Encode: @convention(block) (String) -> String = { s in
            Data(s.utf8).base64EncodedString()
        }
        let b64Decode: @convention(block) (String) -> String = { s in
            let clean = s.trimmingCharacters(in: .whitespacesAndNewlines)
            if let data = Data(base64Encoded: clean, options: .ignoreUnknownCharacters) {
                return String(decoding: data, as: UTF8.self)
            }
            return ""
        }
        let md5Fn: @convention(block) (String) -> String = { s in
            Self.md5Hex(s)
        }
        let hexDecodeFn: @convention(block) (String) -> String = { hex in
            let clean = hex.replacingOccurrences(of: "\\s+", with: "", options: .regularExpression)
            guard clean.count % 2 == 0 else { return "" }
            var data = Data()
            var idx = clean.startIndex
            while idx < clean.endIndex {
                let next = clean.index(idx, offsetBy: 2)
                if let b = UInt8(clean[idx..<next], radix: 16) { data.append(b) }
                idx = next
            }
            return String(decoding: data, as: UTF8.self)
        }
        let encodeUriFn: @convention(block) (String, String) -> String = { str, charset in
            BookSourceEngine.percentEncode(str, charset: charset)
        }
        let getCookieFn: @convention(block) (String) -> String = { targetUrl in
            guard let u = URL(string: BookSourceEngine.normalizeUrl(targetUrl.isEmpty ? baseUrl : targetUrl)),
                  let cookies = HTTPCookieStorage.shared.cookies(for: u) else { return "" }
            return cookies.map { "\($0.name)=\($0.value)" }.joined(separator: "; ")
        }
        let putLocal: @convention(block) (String, String) -> String = { k, v in
            localVars.map[k] = v
            return v
        }
        let getLocal: @convention(block) (String) -> String = { k in
            localVars.map[k] ?? ""
        }
        let evalRuleBridge: @convention(block) (String) -> String = { r in
            ruleEvaluator?(r) ?? ""
        }

        ctx.setObject(unsafeBitCast(syncFetch, to: AnyObject.self), forKeyedSubscript: "__syncFetch" as NSString)
        ctx.setObject(unsafeBitCast(b64Encode, to: AnyObject.self), forKeyedSubscript: "__b64Enc" as NSString)
        ctx.setObject(unsafeBitCast(b64Decode, to: AnyObject.self), forKeyedSubscript: "__b64Dec" as NSString)
        ctx.setObject(unsafeBitCast(md5Fn, to: AnyObject.self), forKeyedSubscript: "__md5" as NSString)
        ctx.setObject(unsafeBitCast(hexDecodeFn, to: AnyObject.self), forKeyedSubscript: "__hexDec" as NSString)
        ctx.setObject(unsafeBitCast(encodeUriFn, to: AnyObject.self), forKeyedSubscript: "__encUri" as NSString)
        ctx.setObject(unsafeBitCast(getCookieFn, to: AnyObject.self), forKeyedSubscript: "__getCookie" as NSString)
        ctx.setObject(unsafeBitCast(putLocal, to: AnyObject.self), forKeyedSubscript: "__putVar" as NSString)
        ctx.setObject(unsafeBitCast(getLocal, to: AnyObject.self), forKeyedSubscript: "__getVar" as NSString)
        ctx.setObject(unsafeBitCast(evalRuleBridge, to: AnyObject.self), forKeyedSubscript: "__evalRule" as NSString)

        let bootstrap = """
        var source = {
          bookSourceUrl: __sourceKey,
          bookSourceName: __sourceName,
          getKey: function() { return __sourceKey; },
          getVariable: function() { return __srcGetVar(); },
          setVariable: function(v) { __srcSetVar(String(v || '')); }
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
          }
        };
        var java = {
          ajax: function(u) { return __syncFetch(String(u || ''), 'GET', '', ''); },
          get: function(k) { return __getVar(String(k || '')); },
          put: function(k, v) { return __putVar(String(k || ''), String(v == null ? '' : v)); },
          post: function(u, body, headers) {
            var h = headers ? (typeof headers === 'string' ? headers : JSON.stringify(headers)) : '';
            return { body: function() { return __syncFetch(String(u || ''), 'POST', String(body || ''), h); } };
          },
          connect: function(u, headers) {
            var h = headers ? (typeof headers === 'string' ? headers : JSON.stringify(headers)) : '';
            return { body: function() { return __syncFetch(String(u || ''), 'GET', '', h); } };
          },
          base64Encode: function(s) { return __b64Enc(String(s || '')); },
          base64Decode: function(s) { return __b64Dec(String(s || '')); },
          hexDecodeToString: function(s) { return __hexDec(String(s || '')); },
          md5Encode: function(s) { return __md5(String(s || '')); },
          md5Encode16: function(s) { return __md5(String(s || '')).substring(8, 24); },
          encodeURI: function(s, cs) { return __encUri(String(s || ''), String(cs || 'UTF-8')); },
          getString: function(r) { return __evalRule(String(r || '')); },
          timeFormat: function(ts) {
            try { return new Date(Number(ts)).toISOString().replace('T', ' ').substring(0, 19); } catch(e) { return ''; }
          },
          t2s: function(s) { return String(s || ''); },
          s2t: function(s) { return String(s || ''); },
          log: function() {}
        };
        """
        ctx.evaluateScript(bootstrap)

        guard let out = ctx.evaluateScript(script), !out.isUndefined, !out.isNull else {
            return nil
        }
        return out.toString()
    }

    private func performSyncHttp(
        urlStr: String,
        baseUrl: String,
        method: String,
        bodyStr: String,
        headersJson: String,
        sourceHeaders: [String: String]
    ) -> String {
        let (cleanUrl, opt) = BookSourceEngine.splitUrlAndOption(urlStr)
        let resolved = BookSourceEngine.resolveUrl(base: baseUrl, relative: cleanUrl)
        guard let url = URL(string: BookSourceEngine.normalizeUrl(resolved)) else { return "" }

        var req = URLRequest(url: url)
        req.timeoutInterval = 10
        let finalMethod = ((opt?["method"] as? String) ?? method).uppercased()
        req.httpMethod = finalMethod == "POST" ? "POST" : "GET"
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")

        var mergedHeaders = sourceHeaders
        if !headersJson.isEmpty, let d = headersJson.data(using: .utf8),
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
        let effectiveBody = (opt?["body"] as? String) ?? bodyStr
        if req.httpMethod == "POST" && !effectiveBody.isEmpty {
            req.httpBody = effectiveBody.data(using: .utf8)
            if req.value(forHTTPHeaderField: "Content-Type") == nil {
                req.setValue(
                    effectiveBody.trimmingCharacters(in: .whitespaces).hasPrefix("{")
                        ? "application/json; charset=UTF-8"
                        : "application/x-www-form-urlencoded; charset=UTF-8",
                    forHTTPHeaderField: "Content-Type"
                )
            }
        }

        let sem = DispatchSemaphore(value: 0)
        var resultText = ""
        let task = session.dataTask(with: req) { data, resp, _ in
            if let data, let resp {
                resultText = BookSourceEngine.decodeText(data, response: resp)
            }
            sem.signal()
        }
        task.resume()
        _ = sem.wait(timeout: .now() + 10.5)
        return resultText
    }

    static func md5Hex(_ string: String) -> String {
        let digest = Insecure.MD5.hash(data: Data(string.utf8))
        return digest.map { String(format: "%02x", $0) }.joined()
    }
}
