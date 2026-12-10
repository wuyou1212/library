import CoreImage
import CoreImage.CIFilterBuiltins
import Foundation
import UIKit
import WebKit

/// 图书馆 iOS 全功能原生网盘服务（夸克 / UC / 阿里云盘 / 115 / 百度）
/// - 支持：桌面版内置网页登录同步、官方原生二维码扫码登录（夸克/阿里/115）、手动粘贴 Cookie/Token、账号状态在线校验；
/// - 支持：夸克/UC/阿里/115 分享链接递归解析选集、自动临时转存并清理、多画质 HLS/原画流直出；
/// - 支持：个人云盘目录层级浏览（供双龙/饭太硬「我的云盘 / 玩偶4K / 八零4K / 蜡笔 / 木偶 / 虎斑 / 二小 / 至臻」直接消费）。
final class CloudDriveService {
    static let shared = CloudDriveService()

    static let desktopUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
    static let quarkClientUA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) quark-cloud-drive/2.5.20 Chrome/100.0.4896.160 Electron/18.3.5.4-b478491100 Safari/537.36 Channel/pckk_other_ch"
    static let ucClientUA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) uc-cloud-drive/2.5.20 Chrome/100.0.4896.160 Electron/18.3.5.4-b478491100 Safari/537.36 Channel/pckk_other_ch"

    struct QrLoginSession: Identifiable {
        let id = UUID()
        let provider: CloudDriveProvider
        let qrUrl: String
        let token: String
        let extraA: String // Aliyun: t | 115: time
        let extraB: String // Aliyun: ck | 115: sign
        let appJumpUrl: String?
    }

    enum QrPollStatus {
        case waiting
        case scanned
        case confirmed(CloudDriveCredentialRecord)
        case expired
        case failed(String)
    }

    private let lock = NSLock()
    private var storeRef: ArchiveStore?
    private var credentials = CloudDriveCredentialsStore()
    private var tempFolderCache: [String: String] = [:]

    private let tlsDelegate = LenientTLSDelegate()
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 16
        cfg.timeoutIntervalForResource = 30
        cfg.httpCookieStorage = HTTPCookieStorage.shared
        cfg.httpShouldSetCookies = true
        return URLSession(configuration: cfg, delegate: tlsDelegate, delegateQueue: nil)
    }()

    func attachStore(_ store: ArchiveStore) {
        lock.lock()
        self.storeRef = store
        self.credentials = store.loadCloudCredentials()
        lock.unlock()
        restoreCookiesIntoSharedStorage()
    }

    // MARK: - 凭证读写与严格登录态判定（彻底修复访客 Cookie 误报「已登录」）

    func credential(for provider: CloudDriveProvider) -> CloudDriveCredentialRecord {
        lock.lock()
        defer { lock.unlock() }
        return credentials[provider]
    }

    func isLoggedIn(_ provider: CloudDriveProvider) -> Bool {
        let rec = credential(for: provider)
        switch provider {
        case .quark, .uc:
            return Self.isValidQuarkOrUcCookie(rec.cookie)
        case .aliyun:
            return !rec.token.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                || !rec.accessToken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                || Self.cookieHasAnyKey(rec.cookie, keys: ["token", "refresh_token", "cna_auth"])
        case .pan115:
            return Self.cookieHasAllKeys(rec.cookie, keys: ["UID", "CID", "SEID"])
        case .baidu:
            return Self.cookieHasAnyKey(rec.cookie, keys: ["BDUSS", "STOKEN"])
        }
    }

    func saveManualCredential(provider: CloudDriveProvider, rawInput: String) -> (ok: Bool, message: String) {
        let trimmed = rawInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return (false, "输入内容不能为空")
        }
        var rec = credential(for: provider)
        switch provider {
        case .quark, .uc:
            guard Self.isValidQuarkOrUcCookie(trimmed) else {
                return (false, "Cookie 中缺少关键登录字段（__pus 或 __puus），请重新复制完整 Cookie")
            }
            rec.cookie = trimmed
        case .aliyun:
            if !trimmed.contains("=") && trimmed.count >= 24 {
                rec.token = trimmed
            } else if let extracted = Self.extractTokenFromJsonOrCookie(trimmed) {
                rec.token = extracted
                if trimmed.contains("=") { rec.cookie = trimmed }
            } else {
                rec.cookie = trimmed
            }
        case .pan115:
            guard Self.cookieHasAllKeys(trimmed, keys: ["UID", "CID", "SEID"]) else {
                return (false, "115 Cookie 需同时包含 UID、CID、SEID 字段")
            }
            rec.cookie = trimmed
        case .baidu:
            guard Self.cookieHasAnyKey(trimmed, keys: ["BDUSS"]) else {
                return (false, "百度网盘 Cookie 中缺少 BDUSS 字段")
            }
            rec.cookie = trimmed
        }
        rec.updatedAt = Date().timeIntervalSince1970
        persistRecord(rec, for: provider)
        injectCookieStringIntoSharedStorage(rec.cookie, provider: provider)
        return (true, "已保存 \(provider.displayName) 凭证")
    }

    private func persistRecord(_ record: CloudDriveCredentialRecord, for provider: CloudDriveProvider) {
        lock.lock()
        credentials[provider] = record
        let snapshot = credentials
        let st = storeRef
        lock.unlock()
        st?.saveCloudCredentials(snapshot)
    }

    /// 从 WKWebsiteDataStore 与 HTTPCookieStorage 提取已登录网盘的真实认证 Cookie 并落盘
    @MainActor
    func syncFromWebViewCookies() async {
        let webCookies: [HTTPCookie] = await withCheckedContinuation { cont in
            WKWebsiteDataStore.default().httpCookieStore.getAllCookies { list in
                cont.resume(returning: list)
            }
        }
        for c in webCookies {
            HTTPCookieStorage.shared.setCookie(c)
        }
        let allCookies = webCookies + (HTTPCookieStorage.shared.cookies ?? [])
        for provider in CloudDriveProvider.allCases {
            var kv: [String: String] = [:]
            for c in allCookies {
                if provider.domainKeywords.contains(where: { c.domain.localizedCaseInsensitiveContains($0) }),
                   !c.name.isEmpty, !c.value.isEmpty {
                    kv[c.name] = c.value
                }
            }
            guard !kv.isEmpty else { continue }
            let header = kv.map { "\($0.key)=\($0.value)" }.joined(separator: "; ")
            switch provider {
            case .quark, .uc:
                if Self.isValidQuarkOrUcCookie(header) {
                    var rec = credential(for: provider)
                    rec.cookie = header
                    rec.updatedAt = Date().timeIntervalSince1970
                    persistRecord(rec, for: provider)
                }
            case .pan115:
                if Self.cookieHasAllKeys(header, keys: ["UID", "CID", "SEID"]) {
                    var rec = credential(for: provider)
                    rec.cookie = header
                    rec.updatedAt = Date().timeIntervalSince1970
                    persistRecord(rec, for: provider)
                }
            case .baidu:
                if Self.cookieHasAnyKey(header, keys: ["BDUSS"]) {
                    var rec = credential(for: provider)
                    rec.cookie = header
                    rec.updatedAt = Date().timeIntervalSince1970
                    persistRecord(rec, for: provider)
                }
            case .aliyun:
                if let tok = kv["refresh_token"] ?? kv["token"], !tok.isEmpty {
                    var rec = credential(for: .aliyun)
                    rec.cookie = header
                    if rec.token.isEmpty { rec.token = tok }
                    rec.updatedAt = Date().timeIntervalSince1970
                    persistRecord(rec, for: .aliyun)
                }
            }
        }
    }

    /// 从阿里云盘登录后的网页 localStorage 提取 refresh_token（桌面版登录成功后自动抓取）
    @MainActor
    func captureAliyunTokenFromWebView(_ webView: WKWebView) async {
        let js = """
        (function() {
          try {
            var raw = localStorage.getItem('token');
            if (raw) return raw;
          } catch(e) {}
          return '';
        })();
        """
        let rawToken: String = await withCheckedContinuation { cont in
            webView.evaluateJavaScript(js) { val, _ in
                cont.resume(returning: (val as? String) ?? "")
            }
        }
        guard !rawToken.isEmpty, let d = rawToken.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return }
        let refresh = (obj["refresh_token"] as? String) ?? ""
        let access = (obj["access_token"] as? String) ?? ""
        guard !refresh.isEmpty || !access.isEmpty else { return }
        var rec = credential(for: .aliyun)
        if !refresh.isEmpty { rec.token = refresh }
        if !access.isEmpty {
            rec.accessToken = access
            rec.accessTokenExpiry = Date().timeIntervalSince1970 + 6000
        }
        if let nick = obj["nick_name"] as? String, !nick.isEmpty { rec.nickname = nick }
        if let did = obj["default_drive_id"] as? String, !did.isEmpty { rec.driveId = did }
        rec.updatedAt = Date().timeIntervalSince1970
        persistRecord(rec, for: .aliyun)
    }

    /// 彻底清除单个或全部网盘凭证（同时清理磁盘、HTTPCookieStorage 与 WKWebsiteDataStore）
    @MainActor
    func clearCredentials(provider: CloudDriveProvider? = nil) async {
        let targets = provider.map { [$0] } ?? CloudDriveProvider.allCases
        let domains = targets.flatMap(\.domainKeywords)

        lock.lock()
        for p in targets {
            credentials[p] = CloudDriveCredentialRecord()
            tempFolderCache.removeValue(forKey: p.rawValue)
        }
        let snapshot = credentials
        let st = storeRef
        lock.unlock()
        st?.saveCloudCredentials(snapshot)

        if let sharedCookies = HTTPCookieStorage.shared.cookies {
            for c in sharedCookies {
                if domains.contains(where: { c.domain.localizedCaseInsensitiveContains($0) }) {
                    HTTPCookieStorage.shared.deleteCookie(c)
                }
            }
        }

        let cookieStore = WKWebsiteDataStore.default().httpCookieStore
        let webCookies: [HTTPCookie] = await withCheckedContinuation { cont in
            cookieStore.getAllCookies { cont.resume(returning: $0) }
        }
        for c in webCookies {
            if domains.contains(where: { c.domain.localizedCaseInsensitiveContains($0) }) {
                await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
                    cookieStore.delete(c) { cont.resume() }
                }
            }
        }
        let dataTypes: Set<String> = [WKWebsiteDataTypeLocalStorage, WKWebsiteDataTypeSessionStorage, WKWebsiteDataTypeCookies]
        let records = await WKWebsiteDataStore.default().dataRecords(ofTypes: dataTypes)
        let matching = records.filter { rec in
            domains.contains(where: { rec.displayName.localizedCaseInsensitiveContains($0) })
        }
        if !matching.isEmpty {
            await WKWebsiteDataStore.default().removeData(ofTypes: dataTypes, for: matching)
        }
    }

    private func restoreCookiesIntoSharedStorage() {
        for p in CloudDriveProvider.allCases {
            let rec = credential(for: p)
            if !rec.cookie.isEmpty {
                injectCookieStringIntoSharedStorage(rec.cookie, provider: p)
            }
        }
    }

    private func injectCookieStringIntoSharedStorage(_ cookieStr: String, provider: CloudDriveProvider) {
        guard !cookieStr.isEmpty, let domain = provider.domainKeywords.first else { return }
        let parts = cookieStr.components(separatedBy: ";")
        for part in parts {
            let trimmed = part.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let eq = trimmed.firstIndex(of: "=") else { continue }
            let name = String(trimmed[..<eq]).trimmingCharacters(in: .whitespaces)
            let value = String(trimmed[trimmed.index(after: eq)...]).trimmingCharacters(in: .whitespaces)
            guard !name.isEmpty else { continue }
            let props: [HTTPCookiePropertyKey: Any] = [
                .domain: ".\(domain)",
                .path: "/",
                .name: name,
                .value: value,
                .expires: Date().addingTimeInterval(30 * 86400)
            ]
            if let cookie = HTTPCookie(properties: props) {
                HTTPCookieStorage.shared.setCookie(cookie)
            }
        }
    }

    // MARK: - 在线实测账号有效性

    func verifyAccount(_ provider: CloudDriveProvider) async -> (ok: Bool, detail: String) {
        var rec = credential(for: provider)
        switch provider {
        case .quark:
            guard Self.isValidQuarkOrUcCookie(rec.cookie) else { return (false, "尚未登录夸克网盘") }
            guard let url = URL(string: "https://drive-pc.quark.cn/1/clouddrive/member?pr=ucpro&fr=pc&fetch_subscribe=true&fetch_identity=true") else {
                return (false, "请求构造失败")
            }
            var req = URLRequest(url: url)
            req.setValue(Self.quarkClientUA, forHTTPHeaderField: "User-Agent")
            req.setValue("https://pan.quark.cn/", forHTTPHeaderField: "Referer")
            req.setValue(rec.cookie, forHTTPHeaderField: "Cookie")
            guard let (data, _) = try? await session.data(for: req),
                  let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  (root["status"] as? Int) == 200 || (root["code"] as? Int) == 0,
                  let d = root["data"] as? [String: Any] else {
                return (false, "夸克 Cookie 已失效，请重新扫码或登录")
            }
            let memberType = (d["member_type"] as? String) ?? ""
            let isVip = memberType.uppercased().contains("VIP")
            rec.vipStatus = isVip ? "SVIP 会员" : "普通用户"
            if let cap = d["total_capacity"] as? NSNumber {
                let gb = Int(cap.doubleValue / (1024 * 1024 * 1024))
                rec.nickname = "\(gb)GB 空间"
            }
            rec.updatedAt = Date().timeIntervalSince1970
            persistRecord(rec, for: .quark)
            return (true, "夸克有效 · \(rec.vipStatus) \(rec.nickname)")

        case .uc:
            guard Self.isValidQuarkOrUcCookie(rec.cookie) else { return (false, "尚未登录 UC 网盘") }
            guard let url = URL(string: "https://pc-api.uc.cn/1/clouddrive/member?pr=UCBrowser&fr=pc&fetch_subscribe=true&fetch_identity=true") else {
                return (false, "请求构造失败")
            }
            var req = URLRequest(url: url)
            req.setValue(Self.ucClientUA, forHTTPHeaderField: "User-Agent")
            req.setValue("https://drive.uc.cn/", forHTTPHeaderField: "Referer")
            req.setValue(rec.cookie, forHTTPHeaderField: "Cookie")
            guard let (data, _) = try? await session.data(for: req),
                  let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  (root["status"] as? Int) == 200 || (root["code"] as? Int) == 0,
                  let d = root["data"] as? [String: Any] else {
                return (false, "UC Cookie 已失效，请重新登录")
            }
            let memberType = (d["member_type"] as? String) ?? ""
            rec.vipStatus = memberType.uppercased().contains("VIP") ? "VIP 会员" : "普通用户"
            rec.updatedAt = Date().timeIntervalSince1970
            persistRecord(rec, for: .uc)
            return (true, "UC 有效 · \(rec.vipStatus)")

        case .aliyun:
            if let refreshed = await refreshAliyunAccessTokenIfNeeded(force: true) {
                return (true, "阿里云盘有效 · \(refreshed.nickname.isEmpty ? "已授权" : refreshed.nickname)")
            }
            return (false, "阿里云盘 Token 无效或已过期，请扫码或重新粘贴 refresh_token")

        case .pan115:
            guard Self.cookieHasAllKeys(rec.cookie, keys: ["UID", "CID", "SEID"]) else { return (false, "尚未登录 115 网盘") }
            guard let url = URL(string: "https://my.115.com/?ct=ajax&ac=nav") else { return (false, "请求失败") }
            var req = URLRequest(url: url)
            req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
            req.setValue(rec.cookie, forHTTPHeaderField: "Cookie")
            guard let (data, _) = try? await session.data(for: req),
                  let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let d = root["data"] as? [String: Any],
                  let userId = d["user_id"], "\(userId)" != "0" else {
                return (false, "115 Cookie 已过期，请重新扫码")
            }
            rec.nickname = (d["user_name"] as? String) ?? "115 用户"
            rec.vipStatus = ((d["vip"] as? Int) ?? 0) > 0 ? "VIP" : "普通"
            rec.updatedAt = Date().timeIntervalSince1970
            persistRecord(rec, for: .pan115)
            return (true, "115 有效 · \(rec.nickname)")

        case .baidu:
            guard Self.cookieHasAnyKey(rec.cookie, keys: ["BDUSS"]) else { return (false, "尚未登录百度网盘") }
            return (true, "已保存百度 BDUSS 凭证")
        }
    }

    // MARK: - 官方原生扫码登录（夸克 / 阿里云盘 / 115）

    func startQrLogin(provider: CloudDriveProvider) async throws -> QrLoginSession {
        switch provider {
        case .quark:
            let reqId = UUID().uuidString.lowercased()
            guard let url = URL(string: "https://uop.quark.cn/cas/ajax/getTokenForQrcodeLogin?client_id=532&v=1.2&request_id=\(reqId)") else {
                throw NSError(domain: "CloudDrive", code: -1, userInfo: [NSLocalizedDescriptionKey: "夸克扫码接口构造失败"])
            }
            var req = URLRequest(url: url)
            req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
            let (data, _) = try await session.data(for: req)
            guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let d = root["data"] as? [String: Any],
                  let members = d["members"] as? [String: Any],
                  let token = members["token"] as? String, !token.isEmpty else {
                throw NSError(domain: "CloudDrive", code: -2, userInfo: [NSLocalizedDescriptionKey: "获取夸克扫码 Token 失败，请改用桌面网页登录"])
            }
            let qrUrl = "https://su.quark.cn/4_eMHBJ?token=\(token)&client_id=532&ssb=weblogin&uc_param_str=&uc_biz_str=S%3Acustom%7COPT%3ASAREA%400%7COPT%3AIMMERSIVE%401%7COPT%3ABACK_BTN_STYLE%400"
            return QrLoginSession(provider: .quark, qrUrl: qrUrl, token: token, extraA: reqId, extraB: "", appJumpUrl: qrUrl)

        case .aliyun:
            guard let url = URL(string: "https://passport.aliyundrive.com/newlogin/qrcode/generate.do?appName=aliyun_drive&fromSite=52&appEntrance=web") else {
                throw NSError(domain: "CloudDrive", code: -1, userInfo: [NSLocalizedDescriptionKey: "阿里扫码接口构造失败"])
            }
            var req = URLRequest(url: url)
            req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
            let (data, _) = try await session.data(for: req)
            guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let content = root["content"] as? [String: Any],
                  let d = content["data"] as? [String: Any],
                  let qrUrl = d["codeContent"] as? String, !qrUrl.isEmpty,
                  let ck = d["ck"] as? String else {
                throw NSError(domain: "CloudDrive", code: -2, userInfo: [NSLocalizedDescriptionKey: "获取阿里云盘二维码失败"])
            }
            let tVal = "\(d["t"] ?? "")"
            return QrLoginSession(provider: .aliyun, qrUrl: qrUrl, token: ck, extraA: tVal, extraB: ck, appJumpUrl: qrUrl)

        case .pan115:
            guard let url = URL(string: "https://qrcodeapi.115.com/api/1.0/web/1.0/token") else {
                throw NSError(domain: "CloudDrive", code: -1, userInfo: [NSLocalizedDescriptionKey: "115 扫码接口构造失败"])
            }
            var req = URLRequest(url: url)
            req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
            let (data, _) = try await session.data(for: req)
            guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let d = root["data"] as? [String: Any],
                  let uid = d["uid"] as? String,
                  let qr = d["qrcode"] as? String else {
                throw NSError(domain: "CloudDrive", code: -2, userInfo: [NSLocalizedDescriptionKey: "获取 115 扫码二维码失败"])
            }
            let timeStr = "\(d["time"] ?? "")"
            let signStr = (d["sign"] as? String) ?? ""
            return QrLoginSession(provider: .pan115, qrUrl: qr, token: uid, extraA: timeStr, extraB: signStr, appJumpUrl: nil)

        default:
            throw NSError(domain: "CloudDrive", code: -3, userInfo: [NSLocalizedDescriptionKey: "\(provider.displayName)请使用桌面版网页登录或粘贴 Cookie"])
        }
    }

    func pollQrLogin(_ qr: QrLoginSession) async -> QrPollStatus {
        switch qr.provider {
        case .quark:
            guard let url = URL(string: "https://uop.quark.cn/cas/ajax/getServiceTicketByQrcodeToken?client_id=532&v=1.2&token=\(qr.token)&request_id=\(qr.extraA)") else {
                return .failed("URL 无效")
            }
            var req = URLRequest(url: url)
            req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
            guard let (data, _) = try? await session.data(for: req),
                  let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                return .waiting
            }
            let status = (root["status"] as? Int) ?? 0
            if status == 50004002 { return .expired }
            if status == 50004001 { return .waiting }
            if status == 2000000,
               let d = root["data"] as? [String: Any],
               let members = d["members"] as? [String: Any],
               let st = members["service_ticket"] as? String, !st.isEmpty {
                if let cookieStr = await exchangeQuarkServiceTicket(st) {
                    var rec = credential(for: .quark)
                    rec.cookie = cookieStr
                    rec.updatedAt = Date().timeIntervalSince1970
                    persistRecord(rec, for: .quark)
                    injectCookieStringIntoSharedStorage(cookieStr, provider: .quark)
                    _ = await verifyAccount(.quark)
                    return .confirmed(credential(for: .quark))
                }
                return .failed("换取夸克登录 Cookie 失败")
            }
            return .waiting

        case .aliyun:
            guard let url = URL(string: "https://passport.aliyundrive.com/newlogin/qrcode/query.do?appName=aliyun_drive&fromSite=52") else {
                return .failed("URL 无效")
            }
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
            req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
            req.httpBody = "t=\(qr.extraA)&ck=\(qr.extraB)".data(using: .utf8)
            guard let (data, _) = try? await session.data(for: req),
                  let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let content = root["content"] as? [String: Any],
                  let d = content["data"] as? [String: Any] else {
                return .waiting
            }
            let qStatus = ((d["qrCodeStatus"] as? String) ?? "").uppercased()
            if qStatus == "EXPIRED" { return .expired }
            if qStatus == "SCANED" { return .scanned }
            if qStatus == "CONFIRMED", let bizB64 = d["bizExt"] as? String,
               let bizData = Data(base64Encoded: bizB64, options: .ignoreUnknownCharacters) {
                let gbkEnc = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)))
                let bizStr = String(data: bizData, encoding: .utf8) ?? String(data: bizData, encoding: gbkEnc) ?? ""
                if let jd = bizStr.data(using: .utf8),
                   let bizObj = try? JSONSerialization.jsonObject(with: jd) as? [String: Any],
                   let loginRes = bizObj["pds_login_result"] as? [String: Any],
                   let refresh = loginRes["refreshToken"] as? String, !refresh.isEmpty {
                    var rec = credential(for: .aliyun)
                    rec.token = refresh
                    rec.accessToken = (loginRes["accessToken"] as? String) ?? ""
                    rec.accessTokenExpiry = Date().timeIntervalSince1970 + 6000
                    rec.driveId = (loginRes["defaultDriveId"] as? String) ?? ""
                    rec.nickname = (loginRes["nickName"] as? String) ?? ""
                    rec.updatedAt = Date().timeIntervalSince1970
                    persistRecord(rec, for: .aliyun)
                    return .confirmed(rec)
                }
                return .failed("解析阿里云盘授权数据失败")
            }
            return .waiting

        case .pan115:
            guard let url = URL(string: "https://qrcodeapi.115.com/get/status/?uid=\(qr.token)&time=\(qr.extraA)&sign=\(qr.extraB)&_=\(Int(Date().timeIntervalSince1970 * 1000))") else {
                return .failed("URL 无效")
            }
            var req = URLRequest(url: url)
            req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
            guard let (data, _) = try? await session.data(for: req),
                  let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let d = root["data"] as? [String: Any] else {
                return .waiting
            }
            let st = (d["status"] as? Int) ?? 0
            if st == -2 || st == -1 { return .expired }
            if st == 1 { return .scanned }
            if st == 2 {
                guard let loginUrl = URL(string: "https://passportapi.115.com/app/1.0/web/1.0/login/qrcode") else {
                    return .failed("登录交换失败")
                }
                var lReq = URLRequest(url: loginUrl)
                lReq.httpMethod = "POST"
                lReq.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
                lReq.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
                lReq.httpBody = "account=\(qr.token)".data(using: .utf8)
                if let (lData, _) = try? await session.data(for: lReq),
                   let lRoot = try? JSONSerialization.jsonObject(with: lData) as? [String: Any],
                   let lObj = lRoot["data"] as? [String: Any],
                   let cookieDict = lObj["cookie"] as? [String: Any] {
                    let cookieStr = cookieDict.map { "\($0.key)=\($0.value)" }.joined(separator: "; ")
                    if Self.cookieHasAllKeys(cookieStr, keys: ["UID", "CID", "SEID"]) {
                        var rec = credential(for: .pan115)
                        rec.cookie = cookieStr
                        rec.updatedAt = Date().timeIntervalSince1970
                        persistRecord(rec, for: .pan115)
                        injectCookieStringIntoSharedStorage(cookieStr, provider: .pan115)
                        _ = await verifyAccount(.pan115)
                        return .confirmed(credential(for: .pan115))
                    }
                }
                return .failed("获取 115 Cookie 失败")
            }
            return .waiting

        default:
            return .failed("不支持扫码")
        }
    }

    private func exchangeQuarkServiceTicket(_ serviceTicket: String) async -> String? {
        guard let url = URL(string: "https://pan.quark.cn/account/info?st=\(serviceTicket)&lw=scan") else { return nil }
        var req = URLRequest(url: url)
        req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://pan.quark.cn/", forHTTPHeaderField: "Referer")
        guard let (_, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse else { return nil }

        var kv: [String: String] = [:]
        if let headers = http.allHeaderFields as? [String: String] {
            let parsed = HTTPCookie.cookies(withResponseHeaderFields: headers, for: url)
            for c in parsed {
                kv[c.name] = c.value
                HTTPCookieStorage.shared.setCookie(c)
            }
        }
        // 触发一次 drive-pc 请求以补全 __puus
        if let sortUrl = URL(string: "https://drive-pc.quark.cn/1/clouddrive/file/sort?pr=ucpro&fr=pc&pdir_fid=0&_page=1&_size=1") {
            var sReq = URLRequest(url: sortUrl)
            sReq.setValue(Self.quarkClientUA, forHTTPHeaderField: "User-Agent")
            sReq.setValue("https://pan.quark.cn/", forHTTPHeaderField: "Referer")
            if !kv.isEmpty {
                sReq.setValue(kv.map { "\($0.key)=\($0.value)" }.joined(separator: "; "), forHTTPHeaderField: "Cookie")
            }
            if let (_, sResp) = try? await session.data(for: sReq),
               let sHttp = sResp as? HTTPURLResponse,
               let sh = sHttp.allHeaderFields as? [String: String] {
                for c in HTTPCookie.cookies(withResponseHeaderFields: sh, for: sortUrl) {
                    kv[c.name] = c.value
                    HTTPCookieStorage.shared.setCookie(c)
                }
            }
        }
        for c in HTTPCookieStorage.shared.cookies ?? [] where c.domain.localizedCaseInsensitiveContains("quark.cn") {
            if kv[c.name] == nil { kv[c.name] = c.value }
        }
        let cookieStr = kv.map { "\($0.key)=\($0.value)" }.joined(separator: "; ")
        return Self.isValidQuarkOrUcCookie(cookieStr) ? cookieStr : nil
    }

    static func generateQRCodeImage(from string: String, dimension: CGFloat = 240) -> UIImage? {
        let context = CIContext()
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(string.utf8)
        filter.correctionLevel = "M"
        guard let outputImage = filter.outputImage else { return nil }
        let scale = dimension / max(1, outputImage.extent.width)
        let scaled = outputImage.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        guard let cgImg = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cgImg)
    }

    // MARK: - 网盘分享链接识别与展开（夸克 / UC / 阿里云盘 / 115）

    static func extractShareUrls(from text: String) -> [(provider: CloudDriveProvider, url: String, passcode: String)] {
        let pattern = #"https?://(?:pan\.quark\.cn|drive\.uc\.cn|www\.alipan\.com|alipan\.com|www\.aliyundrive\.com|aliyundrive\.com|115\.com|115cdn\.com)/s/[A-Za-z0-9_-]+(?:\?[^\s"'<>]*)?"#
        guard let regex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]) else { return [] }
        let matches = regex.matches(in: text, range: NSRange(text.startIndex..., in: text))
        var out: [(CloudDriveProvider, String, String)] = []
        var seen = Set<String>()
        for m in matches {
            guard let r = Range(m.range, in: text) else { continue }
            let rawUrl = String(text[r]).trimmingCharacters(in: CharacterSet(charactersIn: ".,;)]}>\"'"))
            let normKey = rawUrl.components(separatedBy: "#").first ?? rawUrl
            guard seen.insert(normKey).inserted else { continue }
            let low = rawUrl.lowercased()
            let provider: CloudDriveProvider
            if low.contains("quark.cn") { provider = .quark }
            else if low.contains("uc.cn") { provider = .uc }
            else if low.contains("alipan.com") || low.contains("aliyundrive.com") { provider = .aliyun }
            else { provider = .pan115 }

            // 尝试提取附带提取码（pwd=xxxx 或 紧随其后的「提取码：xxxx」）
            var pwd = ""
            if let comps = URLComponents(string: rawUrl),
               let qPwd = comps.queryItems?.first(where: { $0.name.lowercased() == "pwd" || $0.name.lowercased() == "password" })?.value {
                pwd = qPwd
            } else {
                let tailEnd = text.index(r.upperBound, offsetBy: 40, limitedBy: text.endIndex) ?? text.endIndex
                let nearby = String(text[r.upperBound..<tailEnd])
                if let pReg = try? NSRegularExpression(pattern: #"(?:提取码|密码|pwd)[：:\s]*([A-Za-z0-9]{4})"#),
                   let pm = pReg.firstMatch(in: nearby, range: NSRange(nearby.startIndex..., in: nearby)),
                   let pr = Range(pm.range(at: 1), in: nearby) {
                    pwd = String(nearby[pr])
                }
            }
            out.append((provider, rawUrl, pwd))
        }
        return out
    }

    /// 将多条网盘分享链接批量展开为可播放的 `VideoEpisode` 分集列表（按网盘与线路分组）
    func resolveShareUrlsToEpisodes(shareUrls: [(provider: CloudDriveProvider, url: String, passcode: String)]) async -> [VideoEpisode] {
        var allEpisodes: [VideoEpisode] = []
        var globalIdx = 0
        var providerCounter: [CloudDriveProvider: Int] = [:]

        for entry in shareUrls.prefix(8) {
            let lineNum = (providerCounter[entry.provider] ?? 0) + 1
            providerCounter[entry.provider] = lineNum
            let groupName = lineNum == 1 ? "\(entry.provider.shortName)4K" : "\(entry.provider.shortName)4K-\(lineNum)"

            let eps: [VideoEpisode]
            switch entry.provider {
            case .quark:
                eps = await listQuarkOrUcShare(provider: .quark, shareUrl: entry.url, passcode: entry.passcode, groupName: groupName, startIndex: globalIdx)
            case .uc:
                eps = await listQuarkOrUcShare(provider: .uc, shareUrl: entry.url, passcode: entry.passcode, groupName: groupName, startIndex: globalIdx)
            case .aliyun:
                eps = await listAliyunShare(shareUrl: entry.url, passcode: entry.passcode, groupName: groupName, startIndex: globalIdx)
            case .pan115:
                eps = await list115Share(shareUrl: entry.url, passcode: entry.passcode, groupName: groupName, startIndex: globalIdx)
            case .baidu:
                eps = []
            }
            if !eps.isEmpty {
                allEpisodes.append(contentsOf: eps)
                globalIdx += eps.count
            }
        }
        return allEpisodes
    }

    // MARK: - 夸克 / UC 分享目录列举 + 临时转存 + 多画质流获取

    private func apiHost(for provider: CloudDriveProvider) -> (api: String, referer: String, pr: String, ua: String) {
        if provider == .uc {
            return ("https://pc-api.uc.cn", "https://drive.uc.cn/", "UCBrowser", Self.ucClientUA)
        }
        return ("https://drive-pc.quark.cn", "https://pan.quark.cn/", "ucpro", Self.quarkClientUA)
    }

    private func listQuarkOrUcShare(
        provider: CloudDriveProvider,
        shareUrl: String,
        passcode: String,
        groupName: String,
        startIndex: Int
    ) async -> [VideoEpisode] {
        guard let pwdId = Self.extractShareId(from: shareUrl) else { return [] }
        let cfg = apiHost(for: provider)
        let cookie = credential(for: provider).cookie

        // 1. 获取 stoken
        guard let tokenUrl = URL(string: "\(cfg.api)/1/clouddrive/share/sharepage/token?pr=\(cfg.pr)&fr=pc") else { return [] }
        var tReq = URLRequest(url: tokenUrl)
        tReq.httpMethod = "POST"
        tReq.setValue(cfg.ua, forHTTPHeaderField: "User-Agent")
        tReq.setValue(cfg.referer, forHTTPHeaderField: "Referer")
        tReq.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if !cookie.isEmpty { tReq.setValue(cookie, forHTTPHeaderField: "Cookie") }
        let bodyObj: [String: Any] = ["pwd_id": pwdId, "passcode": passcode]
        tReq.httpBody = try? JSONSerialization.data(withJSONObject: bodyObj)

        guard let (tData, _) = try? await session.data(for: tReq),
              let tRoot = try? JSONSerialization.jsonObject(with: tData) as? [String: Any],
              let tObj = tRoot["data"] as? [String: Any],
              let stoken = tObj["stoken"] as? String, !stoken.isEmpty else {
            return []
        }

        // 2. 递归列举视频文件（最多 2 层子文件夹）
        var files: [(name: String, fid: String, shareFidToken: String, sizeMB: Int)] = []
        await collectQuarkOrUcFiles(
            provider: provider,
            pwdId: pwdId,
            stoken: stoken,
            pdirFid: "0",
            depth: 0,
            out: &files
        )

        let sorted = files.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        return sorted.enumerated().map { offset, f in
            let cleanTitle = Self.cleanVideoFileName(f.name, sizeMB: f.sizeMB)
            let payload = "cloud://\(provider.rawValue)|share|\(pwdId)|\(stoken)|\(f.fid)|\(f.shareFidToken)"
            return VideoEpisode(index: startIndex + offset, name: cleanTitle, url: payload, group: groupName)
        }
    }

    private func collectQuarkOrUcFiles(
        provider: CloudDriveProvider,
        pwdId: String,
        stoken: String,
        pdirFid: String,
        depth: Int,
        out: inout [(name: String, fid: String, shareFidToken: String, sizeMB: Int)]
    ) async {
        guard depth <= 2, out.count < 160 else { return }
        let cfg = apiHost(for: provider)
        let cookie = credential(for: provider).cookie
        let encToken = Self.strictQueryEncode(stoken)
        guard let url = URL(string: "\(cfg.api)/1/clouddrive/share/sharepage/detail?pr=\(cfg.pr)&fr=pc&pwd_id=\(pwdId)&stoken=\(encToken)&pdir_fid=\(pdirFid)&force=0&_page=1&_size=100&_fetch_banner=0&_fetch_share=0&_fetch_total=1&_sort=file_type:asc,file_name:asc") else { return }
        var req = URLRequest(url: url)
        req.setValue(cfg.ua, forHTTPHeaderField: "User-Agent")
        req.setValue(cfg.referer, forHTTPHeaderField: "Referer")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any],
              let list = d["list"] as? [[String: Any]] else { return }

        var subFolders: [String] = []
        for item in list {
            let fid = "\(item["fid"] ?? "")"
            let name = (item["file_name"] as? String) ?? ""
            let isDir = (item["dir"] as? Bool) ?? ((item["file_type"] as? Int) == 0)
            if isDir {
                if !fid.isEmpty { subFolders.append(fid) }
            } else if Self.isVideoFileName(name) {
                let token = (item["share_fid_token"] as? String) ?? ""
                let sizeBytes = (item["size"] as? NSNumber)?.int64Value ?? 0
                let sizeMB = Int(sizeBytes / (1024 * 1024))
                out.append((name, fid, token, sizeMB))
            }
        }
        if out.isEmpty || depth == 0 {
            for sub in subFolders.prefix(6) {
                await collectQuarkOrUcFiles(provider: provider, pwdId: pwdId, stoken: stoken, pdirFid: sub, depth: depth + 1, out: &out)
            }
        }
    }

    /// 阿里云盘分享链接解析
    private func listAliyunShare(shareUrl: String, passcode: String, groupName: String, startIndex: Int) async -> [VideoEpisode] {
        guard let shareId = Self.extractShareId(from: shareUrl) else { return [] }
        guard let tokenUrl = URL(string: "https://api.aliyundrive.com/v2/share_link/get_share_token") else { return [] }
        var tReq = URLRequest(url: tokenUrl)
        tReq.httpMethod = "POST"
        tReq.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
        tReq.setValue("application/json", forHTTPHeaderField: "Content-Type")
        tReq.httpBody = try? JSONSerialization.data(withJSONObject: ["share_id": shareId, "share_pwd": passcode])
        guard let (tData, _) = try? await session.data(for: tReq),
              let tRoot = try? JSONSerialization.jsonObject(with: tData) as? [String: Any],
              let shareToken = tRoot["share_token"] as? String, !shareToken.isEmpty else {
            return []
        }

        var files: [(name: String, fileId: String, sizeMB: Int)] = []
        await collectAliyunShareFiles(shareId: shareId, shareToken: shareToken, parentFileId: "root", depth: 0, out: &files)
        let sorted = files.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        return sorted.enumerated().map { offset, f in
            let title = Self.cleanVideoFileName(f.name, sizeMB: f.sizeMB)
            let payload = "cloud://aliyun|share|\(shareId)|\(shareToken)|\(f.fileId)"
            return VideoEpisode(index: startIndex + offset, name: title, url: payload, group: groupName)
        }
    }

    private func collectAliyunShareFiles(
        shareId: String,
        shareToken: String,
        parentFileId: String,
        depth: Int,
        out: inout [(name: String, fileId: String, sizeMB: Int)]
    ) async {
        guard depth <= 2, out.count < 160,
              let url = URL(string: "https://api.aliyundrive.com/adrive/v3/file/list") else { return }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue(shareToken, forHTTPHeaderField: "x-share-token")
        let body: [String: Any] = [
            "share_id": shareId,
            "parent_file_id": parentFileId,
            "limit": 100,
            "order_by": "name",
            "order_direction": "ASC"
        ]
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        guard let (data, _) = try? await session.data(for: req),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let items = root["items"] as? [[String: Any]] else { return }

        var subDirs: [String] = []
        for it in items {
            let type = (it["type"] as? String) ?? ""
            let fid = (it["file_id"] as? String) ?? ""
            let name = (it["name"] as? String) ?? ""
            if type == "folder" {
                if !fid.isEmpty { subDirs.append(fid) }
            } else if Self.isVideoFileName(name) {
                let sz = (it["size"] as? NSNumber)?.int64Value ?? 0
                out.append((name, fid, Int(sz / (1024 * 1024))))
            }
        }
        if out.isEmpty || depth == 0 {
            for sub in subDirs.prefix(6) {
                await collectAliyunShareFiles(shareId: shareId, shareToken: shareToken, parentFileId: sub, depth: depth + 1, out: &out)
            }
        }
    }

    /// 115 分享链接解析
    private func list115Share(shareUrl: String, passcode: String, groupName: String, startIndex: Int) async -> [VideoEpisode] {
        guard let code = Self.extractShareId(from: shareUrl) else { return [] }
        let cookie = credential(for: .pan115).cookie
        guard let url = URL(string: "https://webapi.115.com/share/snap?share_code=\(code)&receive_code=\(passcode)&offset=0&limit=100&cid=") else { return [] }
        var req = URLRequest(url: url)
        req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
        if !cookie.isEmpty { req.setValue(cookie, forHTTPHeaderField: "Cookie") }
        guard let (data, _) = try? await session.data(for: req),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any],
              let list = d["list"] as? [[String: Any]] else { return [] }
        var out: [VideoEpisode] = []
        for (idx, it) in list.enumerated() {
            let name = (it["n"] as? String) ?? ""
            guard Self.isVideoFileName(name) else { continue }
            let fid = "\(it["fid"] ?? "")"
            let sz = (it["s"] as? NSNumber)?.int64Value ?? 0
            let payload = "cloud://pan115|share|\(code)|\(passcode)|\(fid)"
            out.append(VideoEpisode(index: startIndex + idx, name: Self.cleanVideoFileName(name, sizeMB: Int(sz / (1024 * 1024))), url: payload, group: groupName))
        }
        return out
    }

    // MARK: - 网盘单集播放流解析（返回多画质 HLS/MP4 候选）

    func resolveCloudPlayStreams(payload: String) async throws -> [PlayableStream] {
        guard payload.hasPrefix("cloud://") else { return [] }
        let body = String(payload.dropFirst("cloud://".count))
        let parts = body.components(separatedBy: "|")
        guard parts.count >= 3, let provider = CloudDriveProvider(rawValue: parts[0]) else { return [] }
        let mode = parts[1]

        switch provider {
        case .quark, .uc:
            guard isLoggedIn(provider) else {
                throw NSError(domain: "CloudDrive", code: 401, userInfo: [NSLocalizedDescriptionKey: "请先在「配置中心 / 我的云盘」登录\(provider.displayName)后再播放 4K 资源"])
            }
            if mode == "personal" {
                let fid = parts[2]
                return try await fetchQuarkOrUcPlayStreams(provider: provider, fid: fid)
            } else if mode == "share", parts.count >= 6 {
                let pwdId = parts[2], stoken = parts[3], fid = parts[4], shareFidToken = parts[5]
                guard let savedFid = try await saveQuarkOrUcShareToTemp(
                    provider: provider,
                    pwdId: pwdId,
                    stoken: stoken,
                    fid: fid,
                    shareFidToken: shareFidToken
                ) else {
                    throw NSError(domain: "CloudDrive", code: 500, userInfo: [NSLocalizedDescriptionKey: "\(provider.displayName)临时转存失败，请检查网盘剩余容量或重新登录"])
                }
                return try await fetchQuarkOrUcPlayStreams(provider: provider, fid: savedFid)
            }

        case .aliyun:
            guard let cred = await refreshAliyunAccessTokenIfNeeded(force: false), !cred.accessToken.isEmpty else {
                throw NSError(domain: "CloudDrive", code: 401, userInfo: [NSLocalizedDescriptionKey: "请先在「配置中心 / 我的云盘」扫码或填入阿里云盘 Token"])
            }
            if mode == "share", parts.count >= 5 {
                return try await fetchAliyunSharePlayStreams(shareId: parts[2], shareToken: parts[3], fileId: parts[4], accessToken: cred.accessToken)
            } else if mode == "personal", parts.count >= 4 {
                return try await fetchAliyunPersonalPlayStreams(driveId: parts[2], fileId: parts[3], accessToken: cred.accessToken)
            }

        case .pan115:
            guard isLoggedIn(.pan115) else {
                throw NSError(domain: "CloudDrive", code: 401, userInfo: [NSLocalizedDescriptionKey: "请先在「配置中心」登录 115 网盘"])
            }
            if mode == "personal" {
                return try await fetch115PersonalPlayStreams(pickCode: parts[2])
            }
            throw NSError(domain: "CloudDrive", code: 400, userInfo: [NSLocalizedDescriptionKey: "115 分享资源建议先在个人云盘接收后播放"])

        case .baidu:
            throw NSError(domain: "CloudDrive", code: 400, userInfo: [NSLocalizedDescriptionKey: "百度网盘暂不支持分享直链转码，推荐优先使用夸克/UC/阿里 4K 线路"])
        }
        return []
    }

    private func ensureQuarkOrUcTempFolder(provider: CloudDriveProvider) async -> String {
        if let cached = tempFolderCache[provider.rawValue], !cached.isEmpty { return cached }
        let cfg = apiHost(for: provider)
        let cookie = credential(for: provider).cookie
        let targetName = "图书馆临时播放"

        // 查找是否已有临时目录
        if let listUrl = URL(string: "\(cfg.api)/1/clouddrive/file/sort?pr=\(cfg.pr)&fr=pc&pdir_fid=0&_page=1&_size=100&_sort=file_type:asc") {
            var req = URLRequest(url: listUrl)
            req.setValue(cfg.ua, forHTTPHeaderField: "User-Agent")
            req.setValue(cfg.referer, forHTTPHeaderField: "Referer")
            req.setValue(cookie, forHTTPHeaderField: "Cookie")
            if let (data, _) = try? await session.data(for: req),
               let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let d = root["data"] as? [String: Any],
               let list = d["list"] as? [[String: Any]] {
                if let existing = list.first(where: { ($0["file_name"] as? String) == targetName }),
                   let fid = existing["fid"] as? String, !fid.isEmpty {
                    tempFolderCache[provider.rawValue] = fid
                    Task { await self.pruneQuarkOrUcTempFolder(provider: provider, folderFid: fid) }
                    return fid
                }
            }
        }

        // 不存在则自动创建
        if let mkUrl = URL(string: "\(cfg.api)/1/clouddrive/file?pr=\(cfg.pr)&fr=pc") {
            var req = URLRequest(url: mkUrl)
            req.httpMethod = "POST"
            req.setValue(cfg.ua, forHTTPHeaderField: "User-Agent")
            req.setValue(cfg.referer, forHTTPHeaderField: "Referer")
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.setValue(cookie, forHTTPHeaderField: "Cookie")
            req.httpBody = try? JSONSerialization.data(withJSONObject: [
                "pdir_fid": "0",
                "file_name": targetName,
                "dir_path": "",
                "dir_init_lock": false
            ])
            if let (data, _) = try? await session.data(for: req),
               let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let d = root["data"] as? [String: Any],
               let fid = d["fid"] as? String, !fid.isEmpty {
                tempFolderCache[provider.rawValue] = fid
                return fid
            }
        }
        return "0"
    }

    private func pruneQuarkOrUcTempFolder(provider: CloudDriveProvider, folderFid: String) async {
        let cfg = apiHost(for: provider)
        let cookie = credential(for: provider).cookie
        guard let listUrl = URL(string: "\(cfg.api)/1/clouddrive/file/sort?pr=\(cfg.pr)&fr=pc&pdir_fid=\(folderFid)&_page=1&_size=60&_sort=updated_at:desc") else { return }
        var req = URLRequest(url: listUrl)
        req.setValue(cfg.ua, forHTTPHeaderField: "User-Agent")
        req.setValue(cfg.referer, forHTTPHeaderField: "Referer")
        req.setValue(cookie, forHTTPHeaderField: "Cookie")
        guard let (data, _) = try? await session.data(for: req),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any],
              let list = d["list"] as? [[String: Any]],
              list.count > 12 else { return }
        let toDelete = list.dropFirst(8).compactMap { $0["fid"] as? String }
        guard !toDelete.isEmpty, let delUrl = URL(string: "\(cfg.api)/1/clouddrive/file/delete?pr=\(cfg.pr)&fr=pc") else { return }
        var dReq = URLRequest(url: delUrl)
        dReq.httpMethod = "POST"
        dReq.setValue(cfg.ua, forHTTPHeaderField: "User-Agent")
        dReq.setValue(cfg.referer, forHTTPHeaderField: "Referer")
        dReq.setValue("application/json", forHTTPHeaderField: "Content-Type")
        dReq.setValue(cookie, forHTTPHeaderField: "Cookie")
        dReq.httpBody = try? JSONSerialization.data(withJSONObject: [
            "action_type": 2,
            "filelist": toDelete,
            "exclude_fids": []
        ])
        _ = try? await session.data(for: dReq)
    }

    private func saveQuarkOrUcShareToTemp(
        provider: CloudDriveProvider,
        pwdId: String,
        stoken: String,
        fid: String,
        shareFidToken: String
    ) async throws -> String? {
        let cfg = apiHost(for: provider)
        let cookie = credential(for: provider).cookie
        let tempDir = await ensureQuarkOrUcTempFolder(provider: provider)

        guard let saveUrl = URL(string: "\(cfg.api)/1/clouddrive/share/sharepage/save?pr=\(cfg.pr)&fr=pc") else { return nil }
        var req = URLRequest(url: saveUrl)
        req.httpMethod = "POST"
        req.setValue(cfg.ua, forHTTPHeaderField: "User-Agent")
        req.setValue(cfg.referer, forHTTPHeaderField: "Referer")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue(cookie, forHTTPHeaderField: "Cookie")
        let payload: [String: Any] = [
            "fid_list": [fid],
            "fid_token_list": [shareFidToken],
            "to_pdir_fid": tempDir,
            "pwd_id": pwdId,
            "stoken": stoken,
            "pdir_fid": "0",
            "scene": "link"
        ]
        req.httpBody = try? JSONSerialization.data(withJSONObject: payload)
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any],
              let taskId = d["task_id"] as? String, !taskId.isEmpty else {
            return nil
        }

        // 轮询转存任务完成拿到个人盘内 fid
        for retry in 0..<10 {
            if retry > 0 { try? await Task.sleep(nanoseconds: 450_000_000) }
            guard let tUrl = URL(string: "\(cfg.api)/1/clouddrive/task?pr=\(cfg.pr)&fr=pc&task_id=\(taskId)&retry_index=\(retry)") else { break }
            var tReq = URLRequest(url: tUrl)
            tReq.setValue(cfg.ua, forHTTPHeaderField: "User-Agent")
            tReq.setValue(cfg.referer, forHTTPHeaderField: "Referer")
            tReq.setValue(cookie, forHTTPHeaderField: "Cookie")
            guard let (tData, _) = try? await session.data(for: tReq),
                  let tRoot = try? JSONSerialization.jsonObject(with: tData) as? [String: Any],
                  let td = tRoot["data"] as? [String: Any] else { continue }
            let status = (td["status"] as? Int) ?? 0
            if status == 2 {
                if let saveAs = td["save_as"] as? [String: Any],
                   let topFids = saveAs["save_as_top_fids"] as? [String],
                   let firstFid = topFids.first, !firstFid.isEmpty {
                    return firstFid
                }
                break
            } else if status == 3 {
                break
            }
        }
        return nil
    }

    private func fetchQuarkOrUcPlayStreams(provider: CloudDriveProvider, fid: String) async throws -> [PlayableStream] {
        let cfg = apiHost(for: provider)
        let cookie = credential(for: provider).cookie
        let baseHeaders: [String: String] = [
            "User-Agent": cfg.ua,
            "Referer": cfg.referer,
            "Cookie": cookie
        ]
        var streams: [PlayableStream] = []

        // 1. 优先拉取官方多画质转码流（HLS M3U8，iOS AVPlayer 原生直播极速稳定！）
        if let playUrl = URL(string: "\(cfg.api)/1/clouddrive/file/v2/play?pr=\(cfg.pr)&fr=pc") {
            var req = URLRequest(url: playUrl)
            req.httpMethod = "POST"
            req.setValue(cfg.ua, forHTTPHeaderField: "User-Agent")
            req.setValue(cfg.referer, forHTTPHeaderField: "Referer")
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.setValue(cookie, forHTTPHeaderField: "Cookie")
            req.httpBody = try? JSONSerialization.data(withJSONObject: [
                "fid": fid,
                "resolutions": "normal,low,high,super,2k,4k",
                "supports": "fmp4,m3u8"
            ])
            if let (data, _) = try? await session.data(for: req),
               let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let d = root["data"] as? [String: Any],
               let videoList = d["video_list"] as? [[String: Any]] {
                let qualityOrder = ["4k": 0, "2k": 1, "super": 2, "high": 3, "low": 4, "normal": 5]
                let qualityLabel = ["4k": "4K 极清", "2k": "2K 超清", "super": "1080P 超清", "high": "720P 高清", "low": "流畅", "normal": "标清"]
                let sorted = videoList.sorted { a, b in
                    let ra = qualityOrder[((a["resolution"] as? String) ?? "").lowercased()] ?? 9
                    let rb = qualityOrder[((b["resolution"] as? String) ?? "").lowercased()] ?? 9
                    return ra < rb
                }
                for item in sorted {
                    guard let info = item["video_info"] as? [String: Any],
                          let uStr = info["url"] as? String,
                          let u = URL(string: uStr) else { continue }
                    let resKey = ((item["resolution"] as? String) ?? "").lowercased()
                    let label = qualityLabel[resKey] ?? resKey.uppercased()
                    streams.append(PlayableStream(url: u, headers: baseHeaders, quality: "\(provider.shortName) · \(label)"))
                }
            }
        }

        // 2. 补充原画下载直链作为备用线路
        if let dlUrl = URL(string: "\(cfg.api)/1/clouddrive/file/download?pr=\(cfg.pr)&fr=pc") {
            var req = URLRequest(url: dlUrl)
            req.httpMethod = "POST"
            req.setValue(cfg.ua, forHTTPHeaderField: "User-Agent")
            req.setValue(cfg.referer, forHTTPHeaderField: "Referer")
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.setValue(cookie, forHTTPHeaderField: "Cookie")
            req.httpBody = try? JSONSerialization.data(withJSONObject: ["fids": [fid]])
            if let (data, _) = try? await session.data(for: req),
               let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let list = root["data"] as? [[String: Any]],
               let first = list.first,
               let uStr = first["download_url"] as? String,
               let u = URL(string: uStr) {
                streams.append(PlayableStream(url: u, headers: baseHeaders, quality: "\(provider.shortName) · 原画直链"))
            }
        }
        return streams
    }

    // MARK: - 阿里云盘 Token 刷新与多画质流

    private func refreshAliyunAccessTokenIfNeeded(force: Bool) async -> CloudDriveCredentialRecord? {
        var rec = credential(for: .aliyun)
        if !force && !rec.accessToken.isEmpty && rec.accessTokenExpiry > Date().timeIntervalSince1970 + 180 {
            return rec
        }
        let refreshTok = rec.token.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !refreshTok.isEmpty,
              let url = URL(string: "https://auth.alipan.com/v2/account/token") else {
            return rec.accessToken.isEmpty ? nil : rec
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try? JSONSerialization.data(withJSONObject: [
            "grant_type": "refresh_token",
            "refresh_token": refreshTok
        ])
        guard let (data, _) = try? await session.data(for: req),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let access = root["access_token"] as? String, !access.isEmpty else {
            return rec.accessToken.isEmpty ? nil : rec
        }
        rec.accessToken = access
        if let newRef = root["refresh_token"] as? String, !newRef.isEmpty { rec.token = newRef }
        if let did = root["default_drive_id"] as? String, !did.isEmpty { rec.driveId = did }
        if let nick = root["nick_name"] as? String, !nick.isEmpty { rec.nickname = nick }
        let expIn = (root["expires_in"] as? Double) ?? 7200
        rec.accessTokenExpiry = Date().timeIntervalSince1970 + expIn
        rec.updatedAt = Date().timeIntervalSince1970
        persistRecord(rec, for: .aliyun)
        return rec
    }

    private func fetchAliyunSharePlayStreams(shareId: String, shareToken: String, fileId: String, accessToken: String) async throws -> [PlayableStream] {
        guard let url = URL(string: "https://api.aliyundrive.com/v2/file/get_share_link_video_preview_play_info") else { return [] }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
        req.setValue(shareToken, forHTTPHeaderField: "x-share-token")
        req.httpBody = try? JSONSerialization.data(withJSONObject: [
            "share_id": shareId,
            "category": "live_transcoding",
            "file_id": fileId,
            "template_id": ""
        ])
        let (data, _) = try await session.data(for: req)
        return parseAliyunTranscodingStreams(data)
    }

    private func fetchAliyunPersonalPlayStreams(driveId: String, fileId: String, accessToken: String) async throws -> [PlayableStream] {
        guard let url = URL(string: "https://api.aliyundrive.com/v2/file/get_video_preview_play_info") else { return [] }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
        req.httpBody = try? JSONSerialization.data(withJSONObject: [
            "drive_id": driveId,
            "category": "live_transcoding",
            "file_id": fileId,
            "template_id": ""
        ])
        let (data, _) = try await session.data(for: req)
        return parseAliyunTranscodingStreams(data)
    }

    private func parseAliyunTranscodingStreams(_ data: Data) -> [PlayableStream] {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let info = root["video_preview_play_info"] as? [String: Any],
              let list = info["live_transcoding_task_list"] as? [[String: Any]] else { return [] }
        let order = ["QHD": 0, "FHD": 1, "HD": 2, "SD": 3, "LD": 4]
        let names = ["QHD": "2K 超清", "FHD": "1080P", "HD": "720P", "SD": "540P", "LD": "流畅"]
        let sorted = list.sorted { a, b in
            (order[(a["template_id"] as? String) ?? ""] ?? 9) < (order[(b["template_id"] as? String) ?? ""] ?? 9)
        }
        let headers = ["User-Agent": Self.desktopUserAgent, "Referer": "https://www.alipan.com/"]
        return sorted.compactMap { item in
            guard let uStr = item["url"] as? String, uStr.hasPrefix("http"), let u = URL(string: uStr) else { return nil }
            let tid = (item["template_id"] as? String) ?? "HD"
            return PlayableStream(url: u, headers: headers, quality: "阿里 · \(names[tid] ?? tid)")
        }
    }

    private func fetch115PersonalPlayStreams(pickCode: String) async throws -> [PlayableStream] {
        let cookie = credential(for: .pan115).cookie
        guard let url = URL(string: "https://webapi.115.com/files/video?pickcode=\(pickCode)") else { return [] }
        var req = URLRequest(url: url)
        req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue(cookie, forHTTPHeaderField: "Cookie")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let uStr = root["video_url"] as? String, let u = URL(string: uStr) else { return [] }
        return [PlayableStream(url: u, headers: ["User-Agent": Self.desktopUserAgent, "Cookie": cookie, "Referer": "https://115.com/"], quality: "115 · 云播")]
    }

    // MARK: - 个人云盘目录浏览（支持文件夹钻取）

    func listPersonalFiles(
        provider: CloudDriveProvider,
        source: VideoSource,
        folderId: String,
        page: Int
    ) async throws -> (items: [VideoItem], hasMore: Bool) {
        guard isLoggedIn(provider) else {
            throw NSError(domain: "CloudDrive", code: 401, userInfo: [NSLocalizedDescriptionKey: "请先在「网盘配置中心」登录\(provider.displayName)"])
        }
        switch provider {
        case .quark, .uc:
            let cfg = apiHost(for: provider)
            let cookie = credential(for: provider).cookie
            let pdir = folderId.isEmpty ? "0" : folderId
            guard let url = URL(string: "\(cfg.api)/1/clouddrive/file/sort?pr=\(cfg.pr)&fr=pc&pdir_fid=\(pdir)&_page=\(page)&_size=60&_fetch_total=1&_sort=file_type:asc,updated_at:desc") else {
                return ([], false)
            }
            var req = URLRequest(url: url)
            req.setValue(cfg.ua, forHTTPHeaderField: "User-Agent")
            req.setValue(cfg.referer, forHTTPHeaderField: "Referer")
            req.setValue(cookie, forHTTPHeaderField: "Cookie")
            let (data, _) = try await session.data(for: req)
            guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let d = root["data"] as? [String: Any],
                  let list = d["list"] as? [[String: Any]] else { return ([], false) }
            let items: [VideoItem] = list.compactMap { it in
                let fid = "\(it["fid"] ?? "")"
                let name = (it["file_name"] as? String) ?? ""
                let isDir = (it["dir"] as? Bool) ?? ((it["file_type"] as? Int) == 0)
                guard !fid.isEmpty && !name.isEmpty else { return nil }
                if !isDir && !Self.isVideoFileName(name) { return nil }
                let sizeMB = Int(((it["size"] as? NSNumber)?.int64Value ?? 0) / (1024 * 1024))
                let link = isDir ? fid : "cloud://\(provider.rawValue)|personal|\(fid)"
                return VideoItem(
                    id: "\(source.id):\(fid)",
                    title: name,
                    catalogCode: BookSourceEngine.catalogCode(prefix: isDir ? "DR" : "CD", seed: fid),
                    link: link,
                    posterUrl: it["preview_url"] as? String,
                    sourceId: source.id,
                    sourceName: source.name,
                    status: isDir ? "文件夹" : (sizeMB > 0 ? "\(sizeMB) MB" : "视频"),
                    vodTag: isDir ? "folder" : ""
                )
            }
            return (items, list.count >= 60)

        case .aliyun:
            guard let cred = await refreshAliyunAccessTokenIfNeeded(force: false),
                  !cred.accessToken.isEmpty,
                  let url = URL(string: "https://api.aliyundrive.com/adrive/v3/file/list") else {
                return ([], false)
            }
            let driveId = cred.driveId
            guard !driveId.isEmpty else { return ([], false) }
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.setValue("Bearer \(cred.accessToken)", forHTTPHeaderField: "Authorization")
            req.httpBody = try? JSONSerialization.data(withJSONObject: [
                "drive_id": driveId,
                "parent_file_id": folderId.isEmpty ? "root" : folderId,
                "limit": 60,
                "order_by": "updated_at",
                "order_direction": "DESC"
            ])
            let (data, _) = try await session.data(for: req)
            guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let list = root["items"] as? [[String: Any]] else { return ([], false) }
            let items: [VideoItem] = list.compactMap { it in
                let fid = (it["file_id"] as? String) ?? ""
                let name = (it["name"] as? String) ?? ""
                let isDir = (it["type"] as? String) == "folder"
                guard !fid.isEmpty && !name.isEmpty else { return nil }
                if !isDir && !Self.isVideoFileName(name) { return nil }
                let sizeMB = Int(((it["size"] as? NSNumber)?.int64Value ?? 0) / (1024 * 1024))
                let link = isDir ? fid : "cloud://aliyun|personal|\(driveId)|\(fid)"
                return VideoItem(
                    id: "\(source.id):\(fid)",
                    title: name,
                    catalogCode: BookSourceEngine.catalogCode(prefix: isDir ? "DR" : "AL", seed: fid),
                    link: link,
                    posterUrl: it["thumbnail"] as? String,
                    sourceId: source.id,
                    sourceName: source.name,
                    status: isDir ? "文件夹" : (sizeMB > 0 ? "\(sizeMB) MB" : "视频"),
                    vodTag: isDir ? "folder" : ""
                )
            }
            return (items, false)

        case .pan115:
            let cookie = credential(for: .pan115).cookie
            let cid = folderId.isEmpty ? "0" : folderId
            let offset = (page - 1) * 60
            guard let url = URL(string: "https://webapi.115.com/files?aid=1&cid=\(cid)&o=user_ptime&asc=0&offset=\(offset)&show_dir=1&limit=60&format=json") else {
                return ([], false)
            }
            var req = URLRequest(url: url)
            req.setValue(Self.desktopUserAgent, forHTTPHeaderField: "User-Agent")
            req.setValue(cookie, forHTTPHeaderField: "Cookie")
            let (data, _) = try await session.data(for: req)
            guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let list = root["data"] as? [[String: Any]] else { return ([], false) }
            let items: [VideoItem] = list.compactMap { it in
                let name = (it["n"] as? String) ?? ""
                let isDir = it["fid"] == nil
                let idVal = isDir ? "\(it["cid"] ?? "")" : (it["pc"] as? String ?? "")
                guard !idVal.isEmpty && !name.isEmpty else { return nil }
                if !isDir && !Self.isVideoFileName(name) { return nil }
                let link = isDir ? idVal : "cloud://pan115|personal|\(idVal)"
                return VideoItem(
                    id: "\(source.id):\(idVal)",
                    title: name,
                    catalogCode: BookSourceEngine.catalogCode(prefix: isDir ? "DR" : "15", seed: idVal),
                    link: link,
                    sourceId: source.id,
                    sourceName: source.name,
                    status: isDir ? "文件夹" : "视频",
                    vodTag: isDir ? "folder" : ""
                )
            }
            return (items, list.count >= 60)

        case .baidu:
            return ([], false)
        }
    }

    // MARK: - 静态辅助工具

    static func isValidQuarkOrUcCookie(_ cookie: String) -> Bool {
        cookieHasAnyKey(cookie, keys: ["__pus", "__puus"])
    }

    static func cookieHasAnyKey(_ cookie: String, keys: [String]) -> Bool {
        let map = parseCookieString(cookie)
        return keys.contains { k in
            if let v = map[k], !v.isEmpty { return true }
            return false
        }
    }

    static func cookieHasAllKeys(_ cookie: String, keys: [String]) -> Bool {
        let map = parseCookieString(cookie)
        return keys.allSatisfy { k in
            if let v = map[k], !v.isEmpty { return true }
            return false
        }
    }

    private static func parseCookieString(_ raw: String) -> [String: String] {
        var map: [String: String] = [:]
        for part in raw.components(separatedBy: ";") {
            let t = part.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let eq = t.firstIndex(of: "=") else { continue }
            let k = String(t[..<eq]).trimmingCharacters(in: .whitespaces)
            let v = String(t[t.index(after: eq)...]).trimmingCharacters(in: .whitespaces)
            if !k.isEmpty && !v.isEmpty { map[k] = v }
        }
        return map
    }

    private static func extractTokenFromJsonOrCookie(_ raw: String) -> String? {
        if raw.hasPrefix("{"), let d = raw.data(using: .utf8),
           let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any] {
            if let r = obj["refresh_token"] as? String, !r.isEmpty { return r }
            if let r = obj["refreshToken"] as? String, !r.isEmpty { return r }
        }
        let map = parseCookieString(raw)
        return map["refresh_token"] ?? map["token"]
    }

    private static func extractShareId(from url: String) -> String? {
        guard let r = url.range(of: "/s/") else { return nil }
        let tail = String(url[r.upperBound...])
        let id = tail.components(separatedBy: CharacterSet(charactersIn: "?#/&")).first ?? ""
        return id.isEmpty ? nil : id
    }

    static func isVideoFileName(_ name: String) -> Bool {
        let low = name.lowercased()
        let exts = [".mp4", ".mkv", ".avi", ".mov", ".ts", ".m2ts", ".flv", ".webm", ".rmvb", ".wmv", ".m4v", ".mpg", ".mpeg"]
        return exts.contains { low.hasSuffix($0) }
    }

    private static func cleanVideoFileName(_ name: String, sizeMB: Int) -> String {
        var base = name
        if let dot = base.lastIndex(of: ".") {
            base = String(base[..<dot])
        }
        if sizeMB >= 1024 {
            return "\(base) [\(String(format: "%.1fG", Double(sizeMB) / 1024.0))]"
        } else if sizeMB > 0 {
            return "\(base) [\(sizeMB)M]"
        }
        return base
    }

    private static func strictQueryEncode(_ str: String) -> String {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")
        return str.addingPercentEncoding(withAllowedCharacters: allowed) ?? str
    }
}
