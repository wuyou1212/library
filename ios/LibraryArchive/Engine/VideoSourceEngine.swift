import CommonCrypto
import CryptoKit
import Foundation
import SwiftSoup

/// 图书馆 iOS 全协议影视解析引擎（v2.1.0 全面对齐 Android）：
/// 1. 网盘 4K 弹幕全家桶：`csp_Duopan` / `csp_WoGGGuard` / `csp_PanWebShare` / `csp_PanWebShareHJ` / `csp_LibvioGuard` + `CloudDriveService`；
/// 2. 网盘搜索 & 个人云盘 & 推送：`csp_PanSou` / `csp_S_zpsGuard` / `csp_YiSoGuard` / `csp_PanQuark/UC/Ali/115/Baidu` / `csp_Config` / `csp_Push`；
/// 3. 王牌秒播 & 蓝光 APP 协议：`csp_Jpys` / `文才影视.py`、`csp_AppGet` / `csp_AppQi`、`csp_AppRJ` / `csp_AppTT`、`csp_AppFox`、`csp_AppV7`、`csp_App99`、`csp_YunDuo`、`csp_AppYsV2`；
/// 4. 公开 API & 通用智能影视 HTML 引擎：`csp_SP360`（360 影视）、`csp_Dm84` / `csp_AnimeBashi`（巴士动漫）、`csp_Anime1`、厂长/骚火/农民/瓜子/独播/爱看/韩圈/奥特/比特等；
/// 5. 完整版 `XBPQ / XYQHiker` 规则解析器（修复 `$MOBILE_UA` 与 `;;!H` 标记、支持二次截取/线路标题/嗅探词）；
/// 6. 原生 `TVBox JS (DrPy2 / CatVodJS)` + `Mangayomi JS` 运行时（`TvBoxJSRuntime`）；
/// 7. 苹果 CMS JSON / XML、TVBox T4、B站原生点播、豆瓣热播榜、M3U / `#genre#`（支持 `#` 多线路拆分）/ JSON 直播单。
final class VideoSourceEngine {
    private let tlsDelegate = LenientTLSDelegate()
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 14
        cfg.timeoutIntervalForResource = 26
        cfg.httpCookieStorage = HTTPCookieStorage.shared
        return URLSession(configuration: cfg, delegate: tlsDelegate, delegateQueue: nil)
    }()

    struct ImportSummary {
        var sources: [VideoSource]
        var skippedAndroidJarCount: Int
        var skippedNames: [String] = []
        var repoName: String = ""
        var multiRepoUrls: [(name: String, url: String)] = []
    }

    private var liveCache: [String: (categories: [VideoCategory], items: [VideoItem])] = [:]
    private var appGetResolvedHostCache: [String: String] = [:]
    private var appFoxResolvedHostCache: [String: String] = [:]
    private var anime1IndexCache: [[String: Any]]? = nil

    // MARK: - 一键导入片源（TVBox 单仓/多仓 + Mangayomi JS + MacCMS + M3U + WebView 403 兜底）

    func importFromUrl(_ rawUrl: String, customUserAgent: String = "", depth: Int = 0) async throws -> ImportSummary {
        guard depth <= 2 else {
            return ImportSummary(sources: [], skippedAndroidJarCount: 0)
        }
        let candidates = Self.buildMirrorCandidates(rawUrl)
        var lastError: Error?

        var uaList: [String] = []
        let cleanCustom = customUserAgent.trimmingCharacters(in: .whitespacesAndNewlines)
        if !cleanCustom.isEmpty { uaList.append(cleanCustom) }
        uaList.append(contentsOf: ["okhttp/5.3.2", "okhttp/3.15", BookSourceEngine.defaultUserAgent])

        for cand in candidates {
            guard let url = URL(string: cand) else { continue }
            var sawChallenge = false
            for ua in uaList {
                var req = URLRequest(url: url)
                req.timeoutInterval = 14
                req.setValue(ua, forHTTPHeaderField: "User-Agent")
                do {
                    let (data, resp) = try await session.data(for: req)
                    if let http = resp as? HTTPURLResponse {
                        if http.statusCode == 403 || http.statusCode == 503 {
                            sawChallenge = true
                            continue
                        }
                        if !(200..<300).contains(http.statusCode) { continue }
                    }
                    let rawText = Self.extractTextFromRawBytes(data)
                    if let res = await processImportedPayload(rawText: rawText, sourceUrl: cand, customUA: customUserAgent, depth: depth) {
                        return res
                    }
                } catch {
                    lastError = error
                }
            }
            // 遇 403/503 反爬时自动回退无头 WKWebView 拉取配置
            if sawChallenge,
               let rendered = try? await HeadlessWebFetcher.shared.fetchRenderedHtml(urlString: cand, waitSeconds: 1.5, timeoutSeconds: 12.0) {
                let plain = (try? SwiftSoup.parse(rendered.html).text()) ?? rendered.html
                if let res = await processImportedPayload(rawText: plain, sourceUrl: cand, customUA: customUserAgent, depth: depth) {
                    return res
                }
            }
        }
        if let err = lastError { throw err }
        throw NSError(domain: "VideoSourceEngine", code: -1, userInfo: [NSLocalizedDescriptionKey: "未解析出可用的影视站点或直播源"])
    }

    private func processImportedPayload(
        rawText: String,
        sourceUrl: String,
        customUA: String,
        depth: Int
    ) async -> ImportSummary? {
        let subRepos = Self.extractSubRepoUrls(raw: rawText, baseUrl: sourceUrl)
        if !subRepos.isEmpty && depth < 2 {
            // 对齐 Android：多仓优先取首个可用子仓，并附带全部子仓列表供用户切换
            for sub in subRepos.prefix(4) {
                if var subRes = try? await importFromUrl(sub.url, customUserAgent: customUA, depth: depth + 1),
                   (!subRes.sources.isEmpty || subRes.skippedAndroidJarCount > 0) {
                    subRes.repoName = sub.name
                    subRes.multiRepoUrls = subRepos
                    return subRes
                }
            }
        }
        let parsed = Self.parseAnyVideoConfig(raw: rawText, sourceUrl: sourceUrl)
        if !parsed.sources.isEmpty || parsed.skippedAndroidJarCount > 0 {
            return parsed
        }
        return nil
    }

    static func extractSubRepoUrls(raw: String, baseUrl: String) -> [(name: String, url: String)] {
        let unwrapped = unwrapTvBoxPayload(raw.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "\u{FEFF}", with: ""))
        let cleaned = sanitizeJsonControlCharsInStrings(unwrapped)
        guard let data = cleaned.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return []
        }
        if root["sites"] != nil || root["lives"] != nil { return [] }

        var urls: [(String, String)] = []
        if let storeHouse = root["storeHouse"] as? [[String: Any]] {
            for item in storeHouse {
                if let u = (item["sourceUrl"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !u.isEmpty {
                    let n = (item["sourceName"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "子仓"
                    urls.append((n, BookSourceEngine.resolveUrl(base: baseUrl, relative: u)))
                }
            }
        }
        if let urlList = root["urls"] as? [[String: Any]] {
            for item in urlList {
                if let u = (item["url"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !u.isEmpty {
                    let n = (item["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "线路"
                    urls.append((n, BookSourceEngine.resolveUrl(base: baseUrl, relative: u)))
                }
            }
        }
        return urls
    }

    // MARK: - 全格式影视配置识别与导入

    static func parseAnyVideoConfig(raw: String, sourceUrl: String) -> ImportSummary {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "\u{FEFF}", with: "")

        // 1. M3U / `#genre#` 直播单
        if trimmed.hasPrefix("#EXTM3U") || trimmed.contains("#EXTINF:") || trimmed.contains(",#genre#") {
            let name = URL(string: sourceUrl)?.lastPathComponent
                .replacingOccurrences(of: ".m3u8", with: "")
                .replacingOccurrences(of: ".m3u", with: "") ?? "M3U 直播源"
            let src = VideoSource(
                id: "m3u:\(Self.stableHash(sourceUrl))",
                name: name.isEmpty ? "直播片单" : name,
                kind: .m3uPlaylist,
                baseUrl: sourceUrl,
                apiUrl: sourceUrl,
                repoUrl: sourceUrl,
                notes: "M3U / 直播片单"
            )
            return ImportSummary(sources: [src], skippedAndroidJarCount: 0, repoName: src.name)
        }

        // 2. 单文件 Mangayomi JS (`const mangayomiSources = [...]`)
        if trimmed.contains("mangayomiSources") && trimmed.contains("MProvider") {
            if let regex = try? NSRegularExpression(pattern: #"mangayomiSources\s*=\s*(\[[\s\S]*?\])\s*;?"#),
               let m = regex.firstMatch(in: trimmed, range: NSRange(trimmed.startIndex..., in: trimmed)),
               let r = Range(m.range(at: 1), in: trimmed) {
                let arrStr = sanitizeJsonControlCharsInStrings(String(trimmed[r]))
                if let d = arrStr.data(using: .utf8),
                   let arr = try? JSONSerialization.jsonObject(with: d) as? [[String: Any]],
                   let first = arr.first {
                    let name = (first["name"] as? String) ?? "Mangayomi 扩展"
                    let base = (first["baseUrl"] as? String) ?? sourceUrl
                    let src = VideoSource(
                        id: "mgjs:\(Self.stableHash("\(name)|\(sourceUrl)"))",
                        name: name,
                        kind: .mangayomiJs,
                        baseUrl: base,
                        apiUrl: sourceUrl,
                        repoUrl: sourceUrl,
                        extSpec: sourceUrl,
                        isNsfw: (first["isNsfw"] as? Bool) ?? false,
                        notes: "Mangayomi JS 影视扩展"
                    )
                    return ImportSummary(sources: [src], skippedAndroidJarCount: 0, repoName: name)
                }
            }
        }

        // 3. 苹果 CMS XML 单站
        if trimmed.hasPrefix("<?xml") || (trimmed.contains("<rss") && trimmed.contains("<video>")) {
            let host = URL(string: sourceUrl)?.host ?? "XML 采集站"
            let src = VideoSource(
                id: "xml:\(Self.stableHash(sourceUrl))",
                name: host,
                kind: .maccmsXml,
                baseUrl: sourceUrl,
                apiUrl: sourceUrl,
                repoUrl: sourceUrl,
                notes: "苹果 CMS XML 接口"
            )
            return ImportSummary(sources: [src], skippedAndroidJarCount: 0, repoName: host)
        }

        let unwrapped = unwrapTvBoxPayload(trimmed)
        let cleaned = sanitizeJsonControlCharsInStrings(unwrapped)
        guard let data = cleaned.data(using: .utf8),
              let jsonObj = try? JSONSerialization.jsonObject(with: data) else {
            return ImportSummary(sources: [], skippedAndroidJarCount: 0)
        }

        // 4. Mangayomi `anime_index.json` 扩展仓库数组
        if let arr = jsonObj as? [[String: Any]],
           arr.first?["sourceCodeUrl"] != nil {
            var out: [VideoSource] = []
            for entry in arr {
                let langCode = (entry["sourceCodeLanguage"] as? Int) ?? 1
                guard langCode == 1 else { continue } // 仅取 JS 扩展
                let name = (entry["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let codeUrl = (entry["sourceCodeUrl"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                guard !name.isEmpty, codeUrl.hasPrefix("http") else { continue }
                let base = (entry["baseUrl"] as? String) ?? codeUrl
                out.append(VideoSource(
                    id: "mgjs:\(Self.stableHash("\(name)|\(codeUrl)"))",
                    name: name,
                    kind: .mangayomiJs,
                    baseUrl: base,
                    apiUrl: codeUrl,
                    repoUrl: sourceUrl,
                    extSpec: codeUrl,
                    isNsfw: (entry["isNsfw"] as? Bool) ?? false,
                    notes: "Mangayomi JS"
                ))
            }
            return ImportSummary(sources: out, skippedAndroidJarCount: 0, repoName: URL(string: sourceUrl)?.host ?? "Mangayomi 仓库")
        }

        guard let root = jsonObj as? [String: Any] else {
            return ImportSummary(sources: [], skippedAndroidJarCount: 0)
        }

        // 5. 苹果 CMS JSON 单接口
        if root["list"] != nil && root["sites"] == nil && (root["class"] != nil || root["pagecount"] != nil) {
            let host = URL(string: sourceUrl)?.host ?? "苹果CMS"
            let src = VideoSource(
                id: "cms:\(Self.stableHash(sourceUrl))",
                name: host,
                kind: .maccmsJson,
                baseUrl: sourceUrl,
                apiUrl: sourceUrl,
                repoUrl: sourceUrl,
                notes: "苹果 CMS v10 接口"
            )
            return ImportSummary(sources: [src], skippedAndroidJarCount: 0, repoName: host)
        }

        // 6. TVBox 配置全能原生提取（覆盖双龙、饭太硬及主流开源仓全部核心协议！）
        var out: [VideoSource] = []
        var skippedJar = 0
        var skippedNames: [String] = []
        var seenIds = Set<String>()

        if let sites = root["sites"] as? [[String: Any]] {
            for s in sites {
                let key = (s["key"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let name = (s["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? key
                let type: Int = {
                    if let i = s["type"] as? Int { return i }
                    if let str = s["type"] as? String, let i = Int(str.trimmingCharacters(in: .whitespaces)) { return i }
                    return 3
                }()
                let api = (s["api"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let extRaw = Self.stringifyExt(s["ext"], baseUrl: sourceUrl)
                let searchable = ((s["searchable"] as? Int) ?? 1) != 0
                guard !name.isEmpty else { continue }
                let lowApi = api.lowercased()
                let lowName = name.lowercased()

                func appendIfUnique(_ src: VideoSource) {
                    if seenIds.insert(src.id).inserted { out.append(src) }
                }

                // A. 标准开放接口：XML / CMS JSON / T4 / URL 特征识别
                if type == 0 && api.hasPrefix("http") {
                    appendIfUnique(VideoSource(id: "xml:\(Self.stableHash("\(key)|\(api)"))", name: name, kind: .maccmsXml, baseUrl: api, apiUrl: api, repoUrl: sourceUrl, extSpec: extRaw, siteKey: key, searchable: searchable, notes: "苹果 CMS XML"))
                } else if (type == 1 && api.hasPrefix("http")) || (api.hasPrefix("http") && (lowApi.contains("provide/vod") || lowApi.contains("ac=videolist"))) {
                    appendIfUnique(VideoSource(id: "cms:\(Self.stableHash("\(key)|\(api)"))", name: name, kind: .maccmsJson, baseUrl: api, apiUrl: api, repoUrl: sourceUrl, extSpec: extRaw, siteKey: key, searchable: searchable, notes: "苹果 CMS JSON"))
                } else if type == 4 && api.hasPrefix("http") {
                    appendIfUnique(VideoSource(id: "t4:\(Self.stableHash("\(key)|\(api)"))", name: name, kind: .tvboxT4, baseUrl: api, apiUrl: api, repoUrl: sourceUrl, extSpec: extRaw, siteKey: key, searchable: searchable, notes: "TVBox T4 远程站点"))
                }
                // B. TVBox JS 站点（drpy2.min.js / CatVodJS .js）
                else if api.hasPrefix("http") && (lowApi.contains(".js") || lowApi.contains("drpy")) {
                    appendIfUnique(VideoSource(id: "tvjs:\(Self.stableHash("\(key)|\(api)|\(extRaw ?? "")"))", name: name, kind: .tvboxJs, baseUrl: sourceUrl, apiUrl: api, repoUrl: sourceUrl, extSpec: extRaw, siteKey: key, searchable: searchable, notes: "TVBox JS 引擎"))
                }
                // C. 金牌 / 文采秒播（含 `文才影视.py` 自动路由原生协议）
                else if lowApi.contains("csp_jpys") || lowApi.contains("文才影视.py") {
                    let hosts: String = {
                        if let ext = extRaw, ext.contains("http") {
                            if ext.hasPrefix("{"), let d = ext.data(using: .utf8),
                               let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                               let s = o["site"] as? String, !s.isEmpty { return s }
                            return ext
                        }
                        return "https://m.sizhengxt.com,https://m.jiabaide.cn"
                    }()
                    appendIfUnique(VideoSource(id: "jpys:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .jpysApi, baseUrl: "https://m.sizhengxt.com", apiUrl: hosts, repoUrl: sourceUrl, extSpec: hosts, siteKey: key, searchable: true, notes: "电影 / 剧集 / 动漫 / 综艺 · 高清直链秒播"))
                }
                // D. 4K 网盘分享影视站全家桶（玩偶 / 八零 / 蜡笔 / 至臻 / 多多 / 木偶 / 虎斑 / 二小 / 立播）
                else if lowApi.contains("csp_duopan") || lowApi.contains("csp_wogg") || lowApi.contains("csp_panwebshare") || lowApi.contains("csp_libvio") || lowApi.contains("libvio.py") {
                    let defaultHosts: String = {
                        if lowApi.contains("libvio") { return "https://www.libvio.pw,https://www.libvio.cc,https://www.libvio.fun" }
                        if lowApi.contains("wogg") || lowApi.contains("duopan") { return "https://wogg.xxooo.cf,https://woog.nxog.eu.org,https://ogwo.nxog.eu.org,https://www.wogg.one" }
                        return ""
                    }()
                    let spec = (extRaw?.isEmpty == false) ? extRaw! : defaultHosts
                    appendIfUnique(VideoSource(id: "panweb:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .panWebShare, baseUrl: sourceUrl, apiUrl: api, repoUrl: sourceUrl, extSpec: spec, siteKey: key, searchable: true, notes: "4K 弹幕网盘直连 · 夸克/UC/阿里/115"))
                }
                // E. 网盘聚合搜索（聚盘搜 / 盘搜 / 易搜 / 米搜 / 盘她 / 优汐 / 抠抠 / 聚剧剧）
                else if lowApi.contains("csp_pansou") || lowApi.contains("csp_s_zps") || lowApi.contains("csp_yiso") || lowApi.contains("csp_mipanso") || lowApi.contains("csp_ypanso") || lowApi.contains("csp_kkss") || lowApi.contains("csp_uuss") || lowApi.contains("csp_seedhub") {
                    appendIfUnique(VideoSource(id: "pansou:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .panSearch, baseUrl: sourceUrl, apiUrl: api, repoUrl: sourceUrl, extSpec: extRaw, siteKey: key, searchable: true, notes: "网盘资源聚合检索（支持夸克/UC/阿里）"))
                }
                // F. 个人云盘直连浏览（我的夸克 / 我的UC / 我的阿里 / 我的115 / 我的百度）
                else if lowApi.contains("csp_panquark") || lowApi.contains("csp_panuc") || lowApi.contains("csp_panali") || lowApi.contains("csp_panbaidu") || lowApi.contains("csp_pan115") || lowApi.contains("csp_panxunlei") {
                    let providerTag: String = {
                        if lowApi.contains("quark") { return "quark" }
                        if lowApi.contains("uc") { return "uc" }
                        if lowApi.contains("ali") { return "aliyun" }
                        if lowApi.contains("115") { return "pan115" }
                        return "baidu"
                    }()
                    appendIfUnique(VideoSource(id: "mypan:\(Self.stableHash("\(key)|\(providerTag)"))", name: name, kind: .personalCloudDrive, baseUrl: providerTag, apiUrl: api, repoUrl: sourceUrl, extSpec: providerTag, siteKey: key, searchable: false, notes: "个人云盘目录直连浏览与 4K 播放"))
                }
                // G. 网盘配置中心
                else if lowApi.contains("csp_mydrive") || lowApi.contains("csp_config") {
                    appendIfUnique(VideoSource(id: "cloudcfg:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .cloudDriveConfig, baseUrl: "https://pan.quark.cn/list", apiUrl: api, repoUrl: sourceUrl, extSpec: extRaw, siteKey: key, searchable: false, notes: "夸克 / UC / 阿里 / 115 扫码、桌面网页与 Cookie 配置"))
                }
                // H. 手机推送（任意直链或网盘分享链接粘贴秒播）
                else if lowApi.contains("csp_push") {
                    appendIfUnique(VideoSource(id: "push:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .pushLink, baseUrl: "push://local", apiUrl: api, repoUrl: sourceUrl, siteKey: key, searchable: false, notes: "粘贴直链 / 夸克 / UC / 阿里分享链接一键播放"))
                }
                // I. 王牌蓝光 APP 协议族（AppGet / AppQi / AppRJ / AppTT / AppFox / AppV7 / App99 / YunDuo / AppYsV2）
                else if (lowApi.contains("csp_appget") || lowApi.contains("csp_appqi")), let ext = extRaw, !ext.isEmpty {
                    appendIfUnique(VideoSource(id: "appget:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .appGetApi, baseUrl: sourceUrl, apiUrl: api, repoUrl: sourceUrl, extSpec: ext, siteKey: key, searchable: true, notes: "电影 / 剧集 / 动漫 · AES 蓝光秒播"))
                } else if lowApi.contains("csp_apprj") || lowApi.contains("csp_apptt") {
                    appendIfUnique(VideoSource(id: "apprj:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .appRjApi, baseUrl: "http://v.rbotv.cn", apiUrl: api, repoUrl: sourceUrl, extSpec: extRaw, siteKey: key, searchable: true, notes: "热播影视多线接口"))
                } else if lowApi.contains("csp_appfox"), let ext = extRaw, !ext.isEmpty {
                    appendIfUnique(VideoSource(id: "appfox:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .appFoxApi, baseUrl: sourceUrl, apiUrl: api, repoUrl: sourceUrl, extSpec: ext, siteKey: key, searchable: true, notes: "AppFox 蓝光接口"))
                } else if lowApi.contains("csp_appv7"), let ext = extRaw, !ext.isEmpty {
                    appendIfUnique(VideoSource(id: "appv7:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .appV7Api, baseUrl: sourceUrl, apiUrl: api, repoUrl: sourceUrl, extSpec: ext, siteKey: key, searchable: true, notes: "AppV7 蓝光接口"))
                } else if lowApi.contains("csp_app99"), let ext = extRaw, !ext.isEmpty {
                    appendIfUnique(VideoSource(id: "app99:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .app99Api, baseUrl: sourceUrl, apiUrl: api, repoUrl: sourceUrl, extSpec: ext, siteKey: key, searchable: true, notes: "App99 影视接口"))
                } else if lowApi.contains("csp_yunduo"), let ext = extRaw, !ext.isEmpty {
                    appendIfUnique(VideoSource(id: "yunduo:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .yunDuoApi, baseUrl: sourceUrl, apiUrl: api, repoUrl: sourceUrl, extSpec: ext, siteKey: key, searchable: true, notes: "云朵影视接口"))
                } else if lowApi.contains("csp_appysv2"), let extUrl = extRaw, extUrl.hasPrefix("http") {
                    appendIfUnique(VideoSource(id: "appys:\(Self.stableHash("\(key)|\(extUrl)"))", name: name, kind: .appYsV2, baseUrl: extUrl, apiUrl: extUrl, repoUrl: sourceUrl, extSpec: extUrl, siteKey: key, searchable: true, notes: "AppYsV2 原生解析"))
                }
                // J. 360 影视官方公开 JSON API
                else if lowApi.contains("csp_sp360") {
                    appendIfUnique(VideoSource(id: "sp360:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .sp360Api, baseUrl: "https://www.360kan.com", apiUrl: "https://api.web.360kan.com", repoUrl: sourceUrl, siteKey: key, searchable: true, notes: "360 影视公开接口 · 院线/热剧/动漫/综艺"))
                }
                // K. 动漫专站（巴士动漫含双龙 `csp_AnimeBashi` + Anime1）
                else if lowApi.contains("csp_dm84") || lowApi.contains("csp_animebashi") {
                    appendIfUnique(VideoSource(id: "dm84:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .dm84Html, baseUrl: "https://dm84.net", apiUrl: "https://dm84.net", repoUrl: sourceUrl, siteKey: key, searchable: true, notes: "巴士动漫 · 新番/国漫/日漫/剧场版"))
                } else if lowApi.contains("csp_anime1") {
                    appendIfUnique(VideoSource(id: "anime1:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .anime1Api, baseUrl: "https://anime1.me", apiUrl: "https://d1zquzjgwo9yb.cloudfront.net/", repoUrl: sourceUrl, siteKey: key, searchable: true, notes: "Anime1 日漫原生接口"))
                }
                // L. 主流直连 HTML 影视/动漫站（厂长/骚火/农民/瓜子/比特/奥特/独播/爱看/1905/韩圈/原创/糯米/移动/星辰/吉里/赏月/花子/苹果/剧圈/袋鼠）
                else if let presetHost = Self.resolveKnownHtmlVodHost(lowApi: lowApi, extRaw: extRaw) {
                    appendIfUnique(VideoSource(id: "htmlvod:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .genericHtmlVod, baseUrl: presetHost, apiUrl: api, repoUrl: sourceUrl, extSpec: presetHost, siteKey: key, searchable: true, notes: "智能网页解析 + 无头嗅探秒播"))
                }
                // M. XBPQ / XYQHiker 规则站
                else if (lowApi.contains("csp_xbpq") || lowApi.contains("csp_xyqhiker") || lowApi.contains("csp_xyqbiu")), let ext = extRaw, !ext.isEmpty {
                    appendIfUnique(VideoSource(id: "xbpq:\(Self.stableHash("\(key)|\(name)|\(ext.prefix(60))"))", name: name, kind: .xbpqRule, baseUrl: sourceUrl, apiUrl: api, repoUrl: sourceUrl, extSpec: ext, siteKey: key, searchable: true, notes: "XBPQ 规则站"))
                }
                // N. B站（含 `csp_BiliYS` 哔哩影视）
                else if lowApi.contains("csp_bili") {
                    appendIfUnique(VideoSource(id: "bili:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .biliApi, baseUrl: "https://www.bilibili.com/", apiUrl: api, repoUrl: sourceUrl, extSpec: extRaw, siteKey: key, searchable: true, notes: "B站原生高清点播"))
                }
                // O. 豆瓣热播榜（含 `py_douban.py`）
                else if lowApi.contains("csp_douban") || lowApi.contains("csp_doudou") || lowApi.contains("py_douban.py") {
                    appendIfUnique(VideoSource(id: "douban:\(Self.stableHash("\(key)|\(name)"))", name: name, kind: .doubanHot, baseUrl: "https://m.douban.com/", apiUrl: "https://m.douban.com/rexxar/api/v2/subject_collection", repoUrl: sourceUrl, siteKey: key, searchable: false, notes: "豆瓣电影 / 剧集 / 动漫 / 综艺热榜"))
                }
                // P. 本地视频入口
                else if lowApi.contains("csp_localfile") {
                    appendIfUnique(VideoSource(id: "localvid:\(Self.stableHash(key))", name: name, kind: .localVideo, baseUrl: "local://videos", apiUrl: api, repoUrl: sourceUrl, siteKey: key, searchable: false, notes: "设备本地导入视频"))
                }
                // Q. 忽略公告占位项，记录纯私有加密 DEX/Py 站
                else if lowName.contains("请勿相信") || lowName.contains("导航") || lowApi.contains("csp_market") {
                    continue
                } else {
                    skippedJar += 1
                    skippedNames.append(name)
                }
            }
        }

        // 7. 提取 TVBox 直播单（完整保留 `ua`）
        if let lives = root["lives"] as? [[String: Any]] {
            for (idx, live) in lives.enumerated() {
                let customUa = (live["ua"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
                if let u = (live["url"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !u.isEmpty {
                    let resolved = BookSourceEngine.resolveUrl(base: sourceUrl, relative: u)
                    if resolved.hasPrefix("http") {
                        let name = (live["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "直播频道 \(idx + 1)"
                        let src = VideoSource(id: "live:\(Self.stableHash("\(name)|\(resolved)"))", name: name, kind: .m3uPlaylist, baseUrl: resolved, apiUrl: resolved, repoUrl: sourceUrl, userAgent: customUa, notes: "TVBox 直播单")
                        if seenIds.insert(src.id).inserted { out.append(src) }
                    }
                } else if let channels = live["channels"] as? [[String: Any]] {
                    for ch in channels {
                        let cname = (ch["name"] as? String) ?? "直播组 \(idx + 1)"
                        if let rawUrls = ch["urls"] as? [String], let first = rawUrls.first {
                            let clean = first.replacingOccurrences(of: "proxy://do=live&type=txt&ext=", with: "")
                            let decoded = Data(base64Encoded: clean).flatMap { String(data: $0, encoding: .utf8) } ?? first
                            let resolved = BookSourceEngine.resolveUrl(base: sourceUrl, relative: decoded)
                            if resolved.hasPrefix("http") {
                                let src = VideoSource(id: "live:\(Self.stableHash("\(cname)|\(resolved)"))", name: cname, kind: .m3uPlaylist, baseUrl: resolved, apiUrl: resolved, repoUrl: sourceUrl, userAgent: customUa, notes: "TVBox 直播单")
                                if seenIds.insert(src.id).inserted { out.append(src) }
                            }
                        }
                    }
                }
            }
        }
        return ImportSummary(
            sources: out,
            skippedAndroidJarCount: skippedJar,
            skippedNames: skippedNames,
            repoName: URL(string: sourceUrl)?.host ?? "TVBox 配置"
        )
    }

    private static func resolveKnownHtmlVodHost(lowApi: String, extRaw: String?) -> String? {
        if let ext = extRaw {
            if ext.hasPrefix("http") {
                if lowApi.contains("csp_czsapp") || lowApi.contains("csp_saohuo") || lowApi.contains("csp_wwys") || lowApi.contains("dsystv.py") {
                    return ext
                }
            } else if ext.hasPrefix("{"), let d = ext.data(using: .utf8),
                      let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                      let h = (o["host"] as? String) ?? (o["url"] as? String), h.hasPrefix("http") {
                if lowApi.contains("dsystv") || lowApi.contains("csp_czs") || lowApi.contains("csp_saohuo") {
                    return h
                }
            }
        }
        let table: [(String, String)] = [
            ("csp_czsapp", "https://www.4kcz.com"),
            ("csp_newcz", "https://www.czzy77.com"),
            ("csp_saohuo", "https://shdy5.us"),
            ("csp_wwys", "https://vip.wwgz.cn:5200"),
            ("csp_gz360", "https://www.guazitv.tv"),
            ("gzys.py", "https://www.guazitv.tv"),
            ("csp_bttwoo", "https://www.bttwoo.com"),
            ("csp_auete", "https://auete.pro"),
            ("csp_duboku", "https://www.duboku.tv"),
            ("csp_ikanbot", "https://v.ikanbot.com"),
            ("csp_web1905", "https://www.1905.com"),
            ("csp_hxq", "https://www.hanju7.com"),
            ("csp_ycyz", "https://www.ycyz.top"),
            ("csp_nmyswv", "https://www.nmys.org"),
            ("csp_yidong4k", "https://www.yd4k.com"),
            ("csp_xingchen", "https://www.xingchen.tv"),
            ("csp_animegiri", "https://anime.girigirilove.com"),
            ("csp_animetsukimi", "https://www.tsukimi.me"),
            ("csp_animehuazi", "https://www.huazidm.com"),
            ("csp_liteapple", "https://www.pingguotv.com"),
            ("csp_jqq", "https://www.juquanquan.cc"),
            ("csp_appyqk", "https://www.yqkan.cc"),
            ("csp_gulu", "https://www.gulutv.cc")
        ]
        for (token, host) in table {
            if lowApi.contains(token) { return host }
        }
        return nil
    }

    // MARK: - 拉取片库 / 直播列表 / 文件夹与搜索

    func fetchFeed(
        source: VideoSource,
        categoryId: String = "",
        page: Int = 1,
        query: String? = nil,
        folderId: String = ""
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        switch source.kind {
        case .jpysApi:
            return try await fetchJpysFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .panWebShare:
            return try await fetchPanWebShareFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .panSearch:
            return try await fetchPanSearchFeed(source: source, page: page, query: query)
        case .personalCloudDrive:
            let provider = CloudDriveProvider(rawValue: source.extSpec ?? source.baseUrl) ?? .quark
            let res = try await CloudDriveService.shared.listPersonalFiles(provider: provider, source: source, folderId: folderId, page: page)
            return ([VideoCategory(id: "root", name: "\(provider.displayName)根目录")], res.items, res.hasMore)
        case .pushLink:
            return ([VideoCategory(id: "push", name: "链接推送")], [], false)
        case .appGetApi:
            return try await fetchAppGetFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .appRjApi:
            return try await fetchAppRjFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .appFoxApi:
            return try await fetchAppFoxFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .appV7Api, .app99Api, .yunDuoApi:
            return try await fetchGenericAppFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .sp360Api:
            return try await fetchSp360Feed(source: source, categoryId: categoryId, page: page, query: query)
        case .dm84Html:
            return try await fetchDm84Feed(source: source, categoryId: categoryId, page: page, query: query)
        case .anime1Api:
            return try await fetchAnime1Feed(source: source, page: page, query: query)
        case .genericHtmlVod:
            return try await fetchGenericHtmlVodFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .tvboxJs:
            return try await fetchTvBoxJsFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .mangayomiJs:
            return try await fetchMangayomiJsFeed(source: source, page: page, query: query)
        case .m3uPlaylist:
            return try await fetchLiveFeed(source: source, categoryId: categoryId, query: query)
        case .biliApi:
            return try await fetchBiliFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .doubanHot:
            return try await fetchDoubanFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .cloudDriveConfig:
            return ([VideoCategory(id: "cloud", name: "云盘配置")], [], false)
        case .localVideo:
            return ([], [], false)
        case .maccmsXml:
            return try await fetchMacCmsXmlFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .appYsV2:
            return try await fetchAppYsV2Feed(source: source, categoryId: categoryId, page: page, query: query)
        case .xbpqRule:
            return try await fetchXbpqFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .maccmsJson, .tvboxT4:
            return try await fetchMacCmsOrT4Feed(source: source, categoryId: categoryId, page: page, query: query)
        }
    }

    // MARK: - 拉取详情与选集

    func fetchDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        // 1. 若 item.link 本身就是个人云盘文件 `cloud://...`
        if item.link.hasPrefix("cloud://") {
            let ep = VideoEpisode(index: 0, name: item.title, url: item.link, group: source.name)
            return (item, [ep])
        }
        // 2. 若 item.link 本身就是网盘分享链接
        let directShares = CloudDriveService.extractShareUrls(from: item.link)
        if !directShares.isEmpty {
            let eps = await CloudDriveService.shared.resolveShareUrlsToEpisodes(shareUrls: directShares)
            return (item, eps)
        }

        switch source.kind {
        case .jpysApi:
            return try await fetchJpysDetail(item: item, source: source)
        case .panWebShare:
            return try await fetchPanWebShareDetail(item: item, source: source)
        case .panSearch, .pushLink:
            let shares = CloudDriveService.extractShareUrls(from: item.link + " " + item.description)
            if !shares.isEmpty {
                let eps = await CloudDriveService.shared.resolveShareUrlsToEpisodes(shareUrls: shares)
                return (item, eps)
            }
            if item.link.hasPrefix("http") {
                return (item, [VideoEpisode(index: 0, name: item.title, url: item.link, group: "直连推送")])
            }
            return (item, [])
        case .personalCloudDrive:
            return (item, [VideoEpisode(index: 0, name: item.title, url: item.link, group: source.name)])
        case .appGetApi:
            return try await fetchAppGetDetail(item: item, source: source)
        case .appRjApi:
            return try await fetchAppRjDetail(item: item, source: source)
        case .appFoxApi:
            return try await fetchAppFoxDetail(item: item, source: source)
        case .appV7Api, .app99Api, .yunDuoApi:
            return try await fetchGenericAppDetail(item: item, source: source)
        case .sp360Api:
            return try await fetchSp360Detail(item: item, source: source)
        case .dm84Html:
            return try await fetchDm84Detail(item: item, source: source)
        case .anime1Api:
            return try await fetchAnime1Detail(item: item, source: source)
        case .genericHtmlVod:
            return try await fetchGenericHtmlVodDetail(item: item, source: source)
        case .tvboxJs:
            return try await fetchTvBoxJsDetail(item: item, source: source)
        case .mangayomiJs:
            return try await fetchMangayomiJsDetail(item: item, source: source)
        case .m3uPlaylist:
            // 支持多线路 `#` 拆分（如 `url1#url2` 变为 线路1 / 线路2）
            let rawUrls = item.link.components(separatedBy: "#").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { $0.hasPrefix("http") }
            if rawUrls.count > 1 {
                let eps = rawUrls.enumerated().map { i, u in
                    VideoEpisode(index: i, name: "\(item.title) · 线路\(i + 1)", url: u, group: item.status, directStreamUrl: u)
                }
                return (item, eps)
            }
            let ep = VideoEpisode(index: 0, name: item.title, url: item.link, group: item.status, directStreamUrl: item.link)
            return (item, [ep])
        case .biliApi:
            return try await fetchBiliDetail(item: item)
        case .doubanHot, .cloudDriveConfig, .localVideo:
            return (item, [])
        case .maccmsXml:
            return try await fetchMacCmsXmlDetail(item: item, source: source)
        case .appYsV2:
            return try await fetchAppYsV2Detail(item: item, source: source)
        case .xbpqRule:
            return try await fetchXbpqDetail(item: item, source: source)
        case .maccmsJson, .tvboxT4:
            return try await fetchMacCmsOrT4Detail(item: item, source: source)
        }
    }

    // MARK: - 解析全部可播放流（多画质候选 + 外挂字幕 + 网盘流）

    func resolvePlayableStreams(episode: VideoEpisode, source: VideoSource) async throws -> [PlayableStream] {
        var defaultHeaders: [String: String] = [
            "User-Agent": (source.userAgent?.isEmpty == false) ? source.userAgent! : BookSourceEngine.defaultUserAgent
        ]
        if let ref = BookSourceEngine.sanitizeHeaderValue(source.baseUrl), ref.hasPrefix("http") {
            defaultHeaders["Referer"] = ref
        }
        if let extra = episode.extraHeaders {
            for (k, v) in extra { defaultHeaders[k] = v }
        }

        // 1. 网盘流直解（夸克 / UC / 阿里云盘 / 115 多画质 HLS + 原画）
        if episode.url.hasPrefix("cloud://") {
            return try await CloudDriveService.shared.resolveCloudPlayStreams(payload: episode.url)
        }

        // 2. 各专用协议引擎
        if source.kind == .jpysApi {
            return try await resolveJpysStreams(episode: episode, source: source)
        }
        if source.kind == .appGetApi {
            if let s = try await resolveAppGetStream(episode: episode, source: source) { return [s] }
            return []
        }
        if source.kind == .biliApi {
            return try await resolveBiliStreams(episode: episode)
        }
        if source.kind == .anime1Api {
            return try await resolveAnime1Streams(episode: episode)
        }
        if source.kind == .tvboxJs {
            if let jsonStr = await TvBoxJSRuntime.shared.runTvBoxJsAction(source: source, action: "play", arg1: episode.group, arg2: episode.url),
               let parsed = Self.parseTvBoxPlayerJson(jsonStr, defaultHeaders: defaultHeaders),
               !parsed.streams.isEmpty {
                if !parsed.needsSniff { return parsed.streams }
                if let first = parsed.streams.first,
                   let sniffed = await HeadlessWebFetcher.shared.sniffVideoStream(pageUrl: first.url.absoluteString, headers: first.headers, timeoutSeconds: 12.0),
                   let u = URL(string: BookSourceEngine.normalizeUrl(sniffed.streamUrl)) {
                    return [PlayableStream(url: u, headers: sniffed.headers, quality: "嗅探高清")]
                }
                return parsed.streams
            }
        }
        if source.kind == .mangayomiJs {
            if let jsonStr = await TvBoxJSRuntime.shared.runMangayomiAction(source: source, method: "getVideoList", arg1: episode.url),
               let d = jsonStr.data(using: .utf8),
               let arr = try? JSONSerialization.jsonObject(with: d) as? [[String: Any]] {
                let streams: [PlayableStream] = arr.compactMap { o in
                    guard let uStr = (o["url"] as? String) ?? (o["originalUrl"] as? String),
                          let u = URL(string: BookSourceEngine.normalizeUrl(uStr)) else { return nil }
                    var h = defaultHeaders
                    if let hObj = o["headers"] as? [String: Any] {
                        for (k, v) in hObj { h[k] = "\(v)" }
                    }
                    let q = (o["quality"] as? String) ?? "主线"
                    return PlayableStream(url: u, headers: h, quality: q)
                }
                if !streams.isEmpty { return streams }
            }
        }

        if let direct = episode.directStreamUrl, let u = URL(string: BookSourceEngine.normalizeUrl(direct)) {
            return [PlayableStream(url: u, headers: defaultHeaders, quality: "直连线路")]
        }

        if source.kind == .tvboxT4 {
            let base = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            let sep = base.contains("?") ? "&" : "?"
            let eqUrl = episode.url.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? episode.url
            let eqFlag = episode.group.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? episode.group
            if let reqUrl = URL(string: "\(base)\(sep)play=\(eqUrl)&flag=\(eqFlag)") {
                let (data, _) = try await session.data(from: reqUrl)
                let txt = String(decoding: data, as: UTF8.self)
                if let parsed = Self.parseTvBoxPlayerJson(txt, defaultHeaders: defaultHeaders), !parsed.streams.isEmpty {
                    return parsed.streams
                }
            }
        }

        let rawUrl = episode.url.trimmingCharacters(in: .whitespacesAndNewlines)
        let lower = rawUrl.lowercased()
        if lower.hasPrefix("http") && Self.isDirectPlayableMediaUrl(lower) {
            if let u = URL(string: BookSourceEngine.normalizeUrl(rawUrl)) {
                return [PlayableStream(url: u, headers: defaultHeaders, quality: "高清直链")]
            }
        }

        // 兜底：无头 WKWebView 嗅探播放页真实流地址（自动提取页面内嵌 player_aaaa / .m3u8 / .mp4）
        if lower.hasPrefix("http") {
            if let extracted = await tryExtractStreamFromHtmlPage(pageUrl: rawUrl, headers: defaultHeaders) {
                return [extracted]
            }
            if let sniffed = await HeadlessWebFetcher.shared.sniffVideoStream(pageUrl: rawUrl, headers: defaultHeaders, timeoutSeconds: 13.0),
               let u = URL(string: BookSourceEngine.normalizeUrl(sniffed.streamUrl)) {
                return [PlayableStream(url: u, headers: sniffed.headers, quality: "嗅探高清")]
            }
            if let fallbackUrl = URL(string: BookSourceEngine.normalizeUrl(rawUrl)) {
                return [PlayableStream(url: fallbackUrl, headers: defaultHeaders, quality: "原始流")]
            }
        }
        return []
    }

    func resolvePlayableStream(episode: VideoEpisode, source: VideoSource) async throws -> PlayableStream? {
        try await resolvePlayableStreams(episode: episode, source: source).first
    }

    private static func isDirectPlayableMediaUrl(_ lower: String) -> Bool {
        lower.contains(".m3u8") || lower.contains(".mp4") || lower.contains(".flv") || lower.contains(".mkv") || lower.contains("m3u8?") || lower.contains("mp4?")
    }

    /// 先做极速正则解析（提取 MacCMS `player_aaaa={"url":"..."}` 等直链），比开 WebView 快 10 倍
    private func tryExtractStreamFromHtmlPage(pageUrl: String, headers: [String: String]) async -> PlayableStream? {
        guard let u = URL(string: BookSourceEngine.normalizeUrl(pageUrl)) else { return nil }
        var req = URLRequest(url: u)
        req.timeoutInterval = 8
        for (k, v) in headers { req.setValue(v, forHTTPHeaderField: k) }
        guard let (data, resp) = try? await session.data(for: req),
              let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { return nil }
        let html = BookSourceEngine.decodeText(data, response: resp)
        // 1. 匹配 player_aaaa / player_data JSON 里的 url
        if let reg = try? NSRegularExpression(pattern: #"player_(?:aaaa|data)\s*=\s*(\{[\s\S]*?\})\s*;?"#),
           let m = reg.firstMatch(in: html, range: NSRange(html.startIndex..., in: html)),
           let r = Range(m.range(at: 1), in: html),
           let jd = String(html[r]).data(using: .utf8),
           let obj = try? JSONSerialization.jsonObject(with: jd) as? [String: Any],
           var rawU = obj["url"] as? String {
            let encrypt = (obj["encrypt"] as? Int) ?? Int("\(obj["encrypt"] ?? "0")") ?? 0
            if encrypt == 1 {
                rawU = rawU.removingPercentEncoding ?? rawU
            } else if encrypt == 2, let b64d = Data(base64Encoded: rawU),
                      let dec = String(data: b64d, encoding: .utf8) {
                rawU = dec.removingPercentEncoding ?? dec
            }
            rawU = rawU.replacingOccurrences(of: "\\/", with: "/")
            if rawU.hasPrefix("http") && Self.isDirectPlayableMediaUrl(rawU.lowercased()),
               let streamU = URL(string: BookSourceEngine.normalizeUrl(rawU)) {
                var h = headers
                h["Referer"] = pageUrl
                return PlayableStream(url: streamU, headers: h, quality: "直出高清")
            }
        }
        // 2. 页面中直接包含 .m3u8 直链
        if let reg = try? NSRegularExpression(pattern: #"https?://[^\s"'<>\\]+?\.m3u8(?:\?[^\s"'<>\\]*)?"#, options: [.caseInsensitive]),
           let m = reg.firstMatch(in: html, range: NSRange(html.startIndex..., in: html)),
           let r = Range(m.range, in: html) {
            let candidate = String(html[r]).replacingOccurrences(of: "\\/", with: "/")
            if let streamU = URL(string: BookSourceEngine.normalizeUrl(candidate)) {
                var h = headers
                h["Referer"] = pageUrl
                return PlayableStream(url: streamU, headers: h, quality: "直出 HLS")
            }
        }
        return nil
    }

    // MARK: - ★ 引擎 1：金牌 / 文采影视 (`csp_Jpys` / `csp_JpysGuard` / `文才影视.py`)

    private static let jpysSignKey = "cb808529bae6b6be45ecfab29a4889bc"

    private func jpysHosts(for source: VideoSource) -> [String] {
        let raw = source.extSpec ?? source.apiUrl
        let list = raw.components(separatedBy: ",")
            .map { $0.trimmingCharacters(in: CharacterSet(charactersIn: " /")) }
            .filter { $0.hasPrefix("http") }
        return list.isEmpty ? ["https://m.sizhengxt.com", "https://m.jiabaide.cn"] : list
    }

    private func jpysSignedRequest(host: String, path: String, query: String) async throws -> [String: Any] {
        let ts = "\(Int(Date().timeIntervalSince1970 * 1000))"
        let signSource = query.isEmpty ? "key=\(Self.jpysSignKey)&t=\(ts)" : "\(query)&key=\(Self.jpysSignKey)&t=\(ts)"
        let md5Hex = Insecure.MD5.hash(data: Data(signSource.utf8)).map { String(format: "%02x", $0) }.joined()
        let sha1Hex = Insecure.SHA1.hash(data: Data(md5Hex.utf8)).map { String(format: "%02x", $0) }.joined()

        let fullStr = query.isEmpty ? "\(host)\(path)" : "\(host)\(path)?\(query)"
        guard let url = URL(string: BookSourceEngine.normalizeUrl(fullStr)) else { return [:] }
        var req = URLRequest(url: url)
        req.timeoutInterval = 12
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("\(host)/", forHTTPHeaderField: "Referer")
        req.setValue(ts, forHTTPHeaderField: "t")
        req.setValue(sha1Hex, forHTTPHeaderField: "sign")
        req.setValue("58a80c52-138c-48fd-8edb-138fd74d12c8", forHTTPHeaderField: "deviceid")
        let (data, _) = try await session.data(for: req)
        return (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
    }

    private func fetchJpysFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let cats = [
            VideoCategory(id: "1", name: "电影"),
            VideoCategory(id: "2", name: "电视剧"),
            VideoCategory(id: "3", name: "综艺"),
            VideoCategory(id: "4", name: "动漫")
        ]
        for host in jpysHosts(for: source) {
            let path: String
            let qStr: String
            if let kw = query?.trimmingCharacters(in: .whitespacesAndNewlines), !kw.isEmpty {
                let encoded = BookSourceEngine.percentEncode(kw, charset: "UTF-8")
                path = "/api/mw-movie/anonymous/video/searchByWordPageable"
                qStr = "keyword=\(encoded)&pageNum=\(page)&pageSize=18&type=false"
            } else {
                let tid = categoryId.isEmpty ? "1" : categoryId
                path = "/api/mw-movie/anonymous/video/list"
                qStr = "pageNum=\(page)&pageSize=18&type1=\(tid)"
            }
            guard let root = try? await jpysSignedRequest(host: host, path: path, query: qStr),
                  let d = root["data"] as? [String: Any],
                  let list = d["list"] as? [[String: Any]] else { continue }
            let items: [VideoItem] = list.compactMap { o in
                let vid = "\(o["vodId"] ?? "")"
                let title = (o["vodName"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                guard !vid.isEmpty && !title.isEmpty else { return nil }
                let pic = o["vodPic"] as? String
                return VideoItem(
                    id: "\(source.id):\(vid)",
                    title: title,
                    catalogCode: BookSourceEngine.catalogCode(prefix: "JP", seed: vid),
                    link: "\(host)|\(vid)",
                    posterUrl: (pic?.hasPrefix("http") == true) ? pic : nil,
                    posterReferer: "\(host)/",
                    sourceId: source.id,
                    sourceName: source.name,
                    year: String("\(o["vodYear"] ?? "")".prefix(4)),
                    status: (o["vodRemarks"] as? String)?.isEmpty == false ? (o["vodRemarks"] as! String) : "高清",
                    director: (o["vodDirector"] as? String) ?? "",
                    description: (o["vodContent"] as? String)?.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression) ?? ""
                )
            }
            if !items.isEmpty { return (cats, items, items.count >= 18) }
        }
        return (cats, [], false)
    }

    private func fetchJpysDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        let parts = item.link.components(separatedBy: "|")
        let host = parts.count >= 2 ? parts[0] : (jpysHosts(for: source).first ?? "https://m.sizhengxt.com")
        let vid = parts.count >= 2 ? parts[1] : item.link
        let root = try await jpysSignedRequest(host: host, path: "/api/mw-movie/anonymous/video/detail", query: "id=\(vid)")
        guard let d = root["data"] as? [String: Any] else { return (item, []) }
        let epList = (d["episodeList"] as? [[String: Any]]) ?? []
        let eps = epList.enumerated().map { idx, e -> VideoEpisode in
            let nid = "\(e["nid"] ?? idx + 1)"
            let name = (e["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "第\(idx + 1)集"
            return VideoEpisode(index: idx, name: name, url: "\(host)|\(vid)|\(nid)", group: "金牌秒播")
        }
        var updated = item
        if let content = d["vodContent"] as? String, !content.isEmpty {
            updated.description = content.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        }
        return (updated, eps)
    }

    private func resolveJpysStreams(episode: VideoEpisode, source: VideoSource) async throws -> [PlayableStream] {
        let parts = episode.url.components(separatedBy: "|")
        guard parts.count >= 3 else { return [] }
        let host = parts[0], vid = parts[1], nid = parts[2]
        let root = try await jpysSignedRequest(host: host, path: "/api/mw-movie/anonymous/v2/video/episode/url", query: "clientType=1&id=\(vid)&nid=\(nid)")
        guard let d = root["data"] as? [String: Any],
              let list = d["list"] as? [[String: Any]] else { return [] }
        let headers = ["User-Agent": BookSourceEngine.defaultUserAgent, "Referer": "\(host)/"]
        return list.compactMap { entry in
            guard let uStr = entry["url"] as? String, let u = URL(string: BookSourceEngine.normalizeUrl(uStr)) else { return nil }
            let q = (entry["resolutionName"] as? String) ?? (entry["name"] as? String) ?? "高清"
            return PlayableStream(url: u, headers: headers, quality: "秒播 · \(q)")
        }
    }

    // MARK: - ★ 引擎 2：4K 网盘分享影视站全家桶（玩偶/八零/蜡笔/至臻/多多/木偶/虎斑/二小/立播）

    private func panWebShareHosts(for source: VideoSource) -> [String] {
        guard let raw = source.extSpec?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else { return [] }
        if raw.hasPrefix("{"), let d = raw.data(using: .utf8),
           let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any] {
            var hosts: [String] = []
            for key in ["site_urls", "site", "sites", "urls", "url", "host"] {
                if let arr = obj[key] as? [String] {
                    hosts.append(contentsOf: arr)
                } else if let s = obj[key] as? String {
                    hosts.append(contentsOf: s.components(separatedBy: ","))
                }
            }
            let cleaned = hosts.map { $0.trimmingCharacters(in: CharacterSet(charactersIn: " /")) }.filter { $0.hasPrefix("http") }
            if !cleaned.isEmpty { return cleaned }
        }
        return raw.components(separatedBy: ",").map { $0.trimmingCharacters(in: CharacterSet(charactersIn: " /")) }.filter { $0.hasPrefix("http") }
    }

    private func fetchHtmlWithCfFallback(urlStr: String, referer: String? = nil) async -> (html: String, finalUrl: String)? {
        guard let u = URL(string: BookSourceEngine.normalizeUrl(urlStr)) else { return nil }
        var req = URLRequest(url: u)
        req.timeoutInterval = 11
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", forHTTPHeaderField: "Accept")
        req.setValue("zh-CN,zh;q=0.9", forHTTPHeaderField: "Accept-Language")
        if let ref = BookSourceEngine.sanitizeHeaderValue(referer) {
            req.setValue(ref, forHTTPHeaderField: "Referer")
        }
        if let (data, resp) = try? await session.data(for: req),
           let http = resp as? HTTPURLResponse,
           (200..<300).contains(http.statusCode) {
            let text = BookSourceEngine.decodeText(data, response: resp)
            let low = text.lowercased()
            let blocked = text.count < 900 && (low.contains("just a moment") || low.contains("cf-browser-verification") || low.contains("probe.js"))
            if !blocked && text.count > 200 {
                return (text, resp.url?.absoluteString ?? urlStr)
            }
        }
        var h = ["User-Agent": BookSourceEngine.defaultUserAgent]
        if let ref = referer { h["Referer"] = ref }
        if let rendered = try? await HeadlessWebFetcher.shared.fetchRenderedHtml(urlString: urlStr, headers: h, waitSeconds: 1.5, timeoutSeconds: 11.0),
           rendered.html.count > 250 {
            return (rendered.html, rendered.finalUrl)
        }
        return nil
    }

    private func fetchPanWebShareFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let defaultCats = [
            VideoCategory(id: "1", name: "电影"),
            VideoCategory(id: "2", name: "剧集"),
            VideoCategory(id: "3", name: "动漫"),
            VideoCategory(id: "4", name: "综艺")
        ]
        let hosts = panWebShareHosts(for: source)
        guard !hosts.isEmpty else { return (defaultCats, [], false) }

        for host in hosts.prefix(4) {
            let targetUrl: String
            if let q = query?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty {
                let eq = BookSourceEngine.percentEncode(q, charset: "UTF-8")
                targetUrl = "\(host)/index.php/vod/search/page/\(page)/wd/\(eq).html"
            } else if !categoryId.isEmpty {
                if categoryId.hasPrefix("http") {
                    targetUrl = categoryId
                } else {
                    targetUrl = "\(host)/index.php/vod/show/id/\(categoryId)/page/\(page).html"
                }
            } else {
                targetUrl = "\(host)/index.php/vod/show/id/1/page/\(page).html"
            }

            var fetchedOpt = await fetchHtmlWithCfFallback(urlStr: targetUrl, referer: "\(host)/")
            if fetchedOpt == nil && query == nil {
                fetchedOpt = await fetchHtmlWithCfFallback(urlStr: host, referer: "\(host)/")
            }
            guard let fetched = fetchedOpt else {
                continue
            }
            let (parsedCats, items) = Self.parseGenericMacCmsHtmlList(html: fetched.html, baseUrl: fetched.finalUrl, source: source)
            if !items.isEmpty {
                return (parsedCats.isEmpty ? defaultCats : parsedCats, items, items.count >= 12)
            }
        }
        return (defaultCats, [], false)
    }

    private func fetchPanWebShareDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let fetched = await fetchHtmlWithCfFallback(urlStr: item.link, referer: item.posterReferer) else {
            return (item, [])
        }
        var updated = item
        if let doc = try? SwiftSoup.parse(fetched.html, fetched.finalUrl),
           let desc = try? doc.select(".video-info-content, .module-info-introduction-content, .stui-content__desc, .detail-sketch").first()?.text(),
           !desc.isEmpty {
            updated.description = desc.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        // 1. 提取页面内所有夸克 / UC / 阿里 / 115 网盘分享链接并用 CloudDriveService 展开真实 4K 选集！
        let shares = CloudDriveService.extractShareUrls(from: fetched.html)
        var episodes = await CloudDriveService.shared.resolveShareUrlsToEpisodes(shareUrls: shares)

        // 2. 若页面本身也有在线直连播放列表（如立播秒播），一并附加上
        let htmlEps = Self.parseGenericMacCmsHtmlDetailEpisodes(html: fetched.html, baseUrl: fetched.finalUrl, startIndex: episodes.count)
        episodes.append(contentsOf: htmlEps)
        return (updated, episodes)
    }

    // MARK: - ★ 引擎 3：网盘搜索聚合（聚盘搜 / 盘搜 / 易搜 / 聚剧剧）

    private func fetchPanSearchFeed(source: VideoSource, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let cats = [VideoCategory(id: "hot", name: "网盘热搜")]
        let kw = (query?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false) ? query!.trimmingCharacters(in: .whitespacesAndNewlines) : "电影"
        let eq = BookSourceEngine.percentEncode(kw, charset: "UTF-8")

        // 1. 若 ext 指定了 siteUrl（如 聚盘搜 pansou.591668.xyz）
        var searchEndpoints: [String] = []
        if let ext = source.extSpec {
            if ext.hasPrefix("{"), let d = ext.data(using: .utf8),
               let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
               let su = o["siteUrl"] as? String, su.hasPrefix("http") {
                let clean = su.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
                searchEndpoints.append("\(clean)/s?k=\(eq)&page=\(page)")
                searchEndpoints.append("\(clean)/search?q=\(eq)&page=\(page)")
            }
        }
        // 2. 易搜公开检索 API
        if source.apiUrl.lowercased().contains("yiso") {
            let urlStr = "https://yiso.fun/api/search?name=\(eq)&pageNo=\(page)&from=quark"
            if let u = URL(string: urlStr) {
                var req = URLRequest(url: u)
                req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
                req.setValue("https://yiso.fun/", forHTTPHeaderField: "Referer")
                if let ext = source.extSpec, let d = ext.data(using: .utf8),
                   let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                   let ck = o["yiSoCookie"] as? String, !ck.isEmpty {
                    req.setValue(ck, forHTTPHeaderField: "Cookie")
                }
                if let (data, _) = try? await session.data(for: req),
                   let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                   let dObj = root["data"] as? [String: Any],
                   let list = dObj["list"] as? [[String: Any]] {
                    let items: [VideoItem] = list.compactMap { it in
                        let name = (it["name"] as? String) ?? ""
                        let shareUrl = (it["url"] as? String) ?? ""
                        guard !name.isEmpty, shareUrl.hasPrefix("http") else { return nil }
                        return VideoItem(
                            id: "\(source.id):\(Self.stableHash(shareUrl))",
                            title: name,
                            catalogCode: BookSourceEngine.catalogCode(prefix: "PS", seed: shareUrl),
                            link: shareUrl,
                            sourceId: source.id,
                            sourceName: source.name,
                            status: "夸克/网盘",
                            description: shareUrl
                        )
                    }
                    if !items.isEmpty { return (cats, items, items.count >= 10) }
                }
            }
        }

        // 3. 通用网页盘搜 HTML 解析（提取带网盘分享链接或详情页的条目）
        for ep in searchEndpoints {
            if let fetched = await fetchHtmlWithCfFallback(urlStr: ep) {
                let shares = CloudDriveService.extractShareUrls(from: fetched.html)
                if !shares.isEmpty {
                    let items = shares.enumerated().map { idx, sh in
                        VideoItem(
                            id: "\(source.id):\(Self.stableHash(sh.url))",
                            title: "\(kw) · \(sh.provider.shortName)资源 \(idx + 1)",
                            catalogCode: BookSourceEngine.catalogCode(prefix: "PS", seed: sh.url),
                            link: sh.url,
                            sourceId: source.id,
                            sourceName: source.name,
                            status: "\(sh.provider.shortName)4K",
                            description: sh.url
                        )
                    }
                    return (cats, items, false)
                }
            }
        }
        return (cats, [], false)
    }

    // MARK: - ★ 引擎 4：AppRJ / AppFox / AppV7 / App99 / YunDuo 协议族

    private func fetchAppRjFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let host: String = {
            if let ext = source.extSpec, ext.hasPrefix("{"), let d = ext.data(using: .utf8),
               let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
               let u = o["url"] as? String, u.hasPrefix("http") {
                return u.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            }
            return source.baseUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        }()
        let cats = [
            VideoCategory(id: "1", name: "电影"),
            VideoCategory(id: "2", name: "电视剧"),
            VideoCategory(id: "3", name: "综艺"),
            VideoCategory(id: "4", name: "动漫")
        ]
        let urlStr: String
        if let q = query, !q.isEmpty {
            let eq = BookSourceEngine.percentEncode(q, charset: "UTF-8")
            urlStr = "\(host)/v3/home/search?keyword=\(eq)&page=\(page)"
        } else {
            let tid = categoryId.isEmpty ? "1" : categoryId
            urlStr = "\(host)/v3/home/type_search?type_id=\(tid)&page=\(page)"
        }
        guard let u = URL(string: BookSourceEngine.normalizeUrl(urlStr)) else { return (cats, [], false) }
        var req = URLRequest(url: u)
        req.setValue("okhttp/3.15", forHTTPHeaderField: "User-Agent")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return (cats, [], false) }
        let dObj = (root["data"] as? [String: Any]) ?? root
        let rawList = (dObj["list"] as? [[String: Any]]) ?? (root["data"] as? [[String: Any]]) ?? []
        let items = Self.mapStandardVodItems(rawList, source: source)
        return (cats, items, items.count >= 15)
    }

    private func fetchAppRjDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        let host: String = {
            if let ext = source.extSpec, ext.hasPrefix("{"), let d = ext.data(using: .utf8),
               let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
               let u = o["url"] as? String, u.hasPrefix("http") {
                return u.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            }
            return source.baseUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        }()
        guard let u = URL(string: "\(host)/v3/video/detail?vod_id=\(item.link)") else { return (item, []) }
        var req = URLRequest(url: u)
        req.setValue("okhttp/3.15", forHTTPHeaderField: "User-Agent")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any] else { return (item, []) }
        let pf = (d["vod_play_from"] as? String) ?? ""
        let pu = (d["vod_play_url"] as? String) ?? ""
        if !pu.isEmpty {
            return (item, Self.parsePlayEpisodes(playFrom: pf, playUrl: pu))
        }
        var eps: [VideoEpisode] = []
        var idx = 0
        if let list = d["vod_play_list"] as? [[String: Any]] {
            for line in list {
                let gName = (line["name"] as? String) ?? (line["from"] as? String) ?? "热播线路"
                for uo in (line["urls"] as? [[String: Any]]) ?? [] {
                    let n = (uo["name"] as? String) ?? "第\(idx + 1)集"
                    let url = (uo["url"] as? String) ?? ""
                    if !url.isEmpty {
                        eps.append(VideoEpisode(index: idx, name: n, url: url, group: gName, directStreamUrl: Self.isDirectPlayableMediaUrl(url.lowercased()) ? url : nil))
                        idx += 1
                    }
                }
            }
        }
        return (item, eps)
    }

    private func resolveAppFoxHost(for source: VideoSource) async -> String? {
        if let hit = appFoxResolvedHostCache[source.id], !hit.isEmpty { return hit }
        guard let ext = source.extSpec?.trimmingCharacters(in: .whitespacesAndNewlines), !ext.isEmpty else { return nil }
        if ext.hasPrefix("http") && ext.hasSuffix(".json"), let u = URL(string: BookSourceEngine.normalizeUrl(ext)) {
            if let (data, _) = try? await session.data(from: u),
               let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let domain = (obj["apiDomain"] as? String) ?? (obj["host"] as? String) ?? (obj["url"] as? String),
               domain.hasPrefix("http") {
                let clean = domain.trimmingCharacters(in: CharacterSet(charactersIn: " /"))
                appFoxResolvedHostCache[source.id] = clean
                return clean
            }
        }
        if ext.hasPrefix("{"), let d = ext.data(using: .utf8),
           let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
           let domain = (obj["host"] as? String) ?? (obj["apiDomain"] as? String) ?? (obj["url"] as? String),
           domain.hasPrefix("http") {
            let clean = domain.trimmingCharacters(in: CharacterSet(charactersIn: " /"))
            appFoxResolvedHostCache[source.id] = clean
            return clean
        }
        return nil
    }

    private func fetchAppFoxFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        guard let host = await resolveAppFoxHost(for: source) else { return ([], [], false) }
        var proxySrc = source
        proxySrc.kind = .maccmsJson
        proxySrc.apiUrl = "\(host)/api.php/provide/vod/"
        proxySrc.baseUrl = host
        if let res = try? await fetchMacCmsOrT4Feed(source: proxySrc, categoryId: categoryId, page: page, query: query), !res.items.isEmpty {
            return res
        }
        // AppFox 变体路径 `/api.php/appfox/...`
        let urlStr = (query?.isEmpty == false)
            ? "\(host)/api.php/appfox/search?wd=\(BookSourceEngine.percentEncode(query!, charset: "UTF-8"))&pg=\(page)"
            : "\(host)/api.php/appfox/list?t=\(categoryId.isEmpty ? "1" : categoryId)&pg=\(page)"
        guard let u = URL(string: BookSourceEngine.normalizeUrl(urlStr)) else { return ([], [], false) }
        var req = URLRequest(url: u)
        req.setValue("okhttp/3.15", forHTTPHeaderField: "User-Agent")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return ([], [], false) }
        let cats: [VideoCategory] = (root["class"] as? [[String: Any]] ?? []).compactMap { c in
            let id = "\(c["type_id"] ?? "")", name = "\(c["type_name"] ?? "")"
            return (!id.isEmpty && !name.isEmpty) ? VideoCategory(id: id, name: name) : nil
        }
        let items = Self.mapStandardVodItems((root["list"] as? [[String: Any]]) ?? [], source: source)
        return (cats, items, items.count >= 15)
    }

    private func fetchAppFoxDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let host = await resolveAppFoxHost(for: source) else { return (item, []) }
        var proxySrc = source
        proxySrc.kind = .maccmsJson
        proxySrc.apiUrl = "\(host)/api.php/provide/vod/"
        return try await fetchMacCmsOrT4Detail(item: item, source: proxySrc)
    }

    private func fetchGenericAppFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        guard let ext = source.extSpec, let d = ext.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let rawHost = (obj["host"] as? String) ?? (obj["url"] as? String),
              rawHost.hasPrefix("http") else { return ([], [], false) }
        let host = rawHost.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        for suffix in ["/api.php/provide/vod/", "/provide/vod/", ""] {
            var proxySrc = source
            proxySrc.kind = .maccmsJson
            proxySrc.apiUrl = suffix.isEmpty ? host : "\(host)\(suffix)"
            if let res = try? await fetchMacCmsOrT4Feed(source: proxySrc, categoryId: categoryId, page: page, query: query), !res.items.isEmpty {
                return res
            }
        }
        return ([], [], false)
    }

    private func fetchGenericAppDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let ext = source.extSpec, let d = ext.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let rawHost = (obj["host"] as? String) ?? (obj["url"] as? String),
              rawHost.hasPrefix("http") else { return (item, []) }
        let host = rawHost.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        for suffix in ["/api.php/provide/vod/", "/provide/vod/", ""] {
            var proxySrc = source
            proxySrc.kind = .maccmsJson
            proxySrc.apiUrl = suffix.isEmpty ? host : "\(host)\(suffix)"
            if let res = try? await fetchMacCmsOrT4Detail(item: item, source: proxySrc), !res.1.isEmpty {
                return res
            }
        }
        return (item, [])
    }

    // MARK: - ★ 引擎 5：360 影视公开接口 (`csp_SP360`, `api.web.360kan.com`)

    private func fetchSp360Feed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let cats = [
            VideoCategory(id: "1", name: "电影"),
            VideoCategory(id: "2", name: "电视剧"),
            VideoCategory(id: "4", name: "动漫"),
            VideoCategory(id: "3", name: "综艺")
        ]
        if let q = query?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty {
            let eq = BookSourceEngine.percentEncode(q, charset: "UTF-8")
            guard let u = URL(string: "https://api.so.360kan.com/index?force_v=1&kw=\(eq)&pageno=\(page)") else { return (cats, [], false) }
            var req = URLRequest(url: u)
            req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
            let (data, _) = try await session.data(for: req)
            guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let d = root["data"] as? [String: Any],
                  let longData = d["longData"] as? [String: Any],
                  let rows = longData["rows"] as? [[String: Any]] else { return (cats, [], false) }
            let items: [VideoItem] = rows.compactMap { row in
                let id = "\(row["en_id"] ?? "")"
                let catId = "\(row["cat_id"] ?? "1")"
                let title = ((row["titleTxt"] as? String) ?? (row["title"] as? String) ?? "")
                    .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                guard !id.isEmpty && !title.isEmpty else { return nil }
                let rawCover = (row["cover"] as? String) ?? ""
                let cover = rawCover.hasPrefix("//") ? "https:\(rawCover)" : rawCover
                return VideoItem(
                    id: "\(source.id):\(catId)_\(id)",
                    title: title,
                    catalogCode: BookSourceEngine.catalogCode(prefix: "S3", seed: id),
                    link: "\(catId)|\(id)",
                    posterUrl: cover.hasPrefix("http") ? cover : nil,
                    sourceId: source.id,
                    sourceName: source.name,
                    year: "\(row["year"] ?? "")",
                    status: (row["coverInfo"] as? [String: Any])?["txt"] as? String ?? "高清",
                    description: (row["description"] as? String) ?? ""
                )
            }
            return (cats, items, false)
        }

        let catId = categoryId.isEmpty ? "1" : categoryId
        guard let u = URL(string: "https://api.web.360kan.com/v1/filter/list?catid=\(catId)&size=21&pageno=\(page)") else { return (cats, [], false) }
        var req = URLRequest(url: u)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.360kan.com/", forHTTPHeaderField: "Referer")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any],
              let movies = d["movies"] as? [[String: Any]] else { return (cats, [], false) }
        let items: [VideoItem] = movies.compactMap { m in
            let id = "\(m["id"] ?? "")"
            let title = (m["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !id.isEmpty && !title.isEmpty else { return nil }
            let rawPic = (m["cdncover"] as? String) ?? (m["cover"] as? String) ?? ""
            let pic = rawPic.hasPrefix("//") ? "https:\(rawPic)" : rawPic
            let douban = (m["doubanscore"] as? String) ?? ""
            let upInfo = (m["upinfo"] as? String) ?? ""
            let status = !upInfo.isEmpty ? "更新至\(upInfo)集" : (!douban.isEmpty ? "评分 \(douban)" : "高清")
            return VideoItem(
                id: "\(source.id):\(catId)_\(id)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "S3", seed: id),
                link: "\(catId)|\(id)",
                posterUrl: pic.hasPrefix("http") ? pic : nil,
                sourceId: source.id,
                sourceName: source.name,
                year: "\(m["pubdate"] ?? "")".prefix(4).description,
                status: status,
                description: (m["description"] as? String) ?? ""
            )
        }
        return (cats, items, items.count >= 18)
    }

    private func fetchSp360Detail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        let parts = item.link.components(separatedBy: "|")
        guard parts.count >= 2 else { return (item, []) }
        let cat = parts[0], id = parts[1]
        guard let u = URL(string: "https://api.web.360kan.com/v1/detail?cat=\(cat)&id=\(id)") else { return (item, []) }
        var req = URLRequest(url: u)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.360kan.com/", forHTTPHeaderField: "Referer")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any] else { return (item, []) }
        var updated = item
        if let desc = d["description"] as? String, !desc.isEmpty { updated.description = desc }
        var eps: [VideoEpisode] = []
        var idx = 0
        if let playlinks = d["playlinksdetail"] as? [String: Any] {
            for (site, val) in playlinks {
                if let o = val as? [String: Any], let playU = o["default_url"] as? String, playU.hasPrefix("http") {
                    eps.append(VideoEpisode(index: idx, name: "正片", url: playU, group: site.uppercased()))
                    idx += 1
                }
            }
        }
        if let allup = d["allepidetail"] as? [String: Any] {
            for (site, val) in allup {
                if let list = val as? [[String: Any]] {
                    for ep in list {
                        let playU = (ep["url"] as? String) ?? ""
                        let num = "\(ep["playlink_num"] ?? idx + 1)"
                        if playU.hasPrefix("http") {
                            eps.append(VideoEpisode(index: idx, name: "第\(num)集", url: playU, group: site.uppercased()))
                            idx += 1
                        }
                    }
                }
            }
        }
        return (updated, eps)
    }

    // MARK: - ★ 引擎 6：Anime1 日漫原生接口 (`csp_Anime1Guard`)

    private func fetchAnime1Feed(source: VideoSource, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let cats = [VideoCategory(id: "all", name: "全部新番")]
        let allRows: [[String: Any]]
        if let cached = anime1IndexCache, !cached.isEmpty {
            allRows = cached
        } else {
            guard let u = URL(string: "https://d1zquzjgwo9yb.cloudfront.net/") else { return (cats, [], false) }
            let (data, _) = try await session.data(from: u)
            guard let rawArr = try? JSONSerialization.jsonObject(with: data) as? [[Any]] else { return (cats, [], false) }
            allRows = rawArr.compactMap { row in
                guard row.count >= 5 else { return nil }
                return [
                    "id": "\(row[0])",
                    "title": "\(row[1])",
                    "status": "\(row[2])",
                    "year": "\(row[3])",
                    "season": "\(row[4])"
                ]
            }
            anime1IndexCache = allRows
        }

        let filtered: [[String: Any]]
        if let q = query?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty {
            filtered = allRows.filter { ("\($0["title"] ?? "")").localizedCaseInsensitiveContains(q) }
        } else {
            filtered = allRows
        }
        let pageSize = 24
        let start = (page - 1) * pageSize
        guard start < filtered.count else { return (cats, [], false) }
        let slice = Array(filtered[start..<min(filtered.count, start + pageSize)])
        let items = slice.map { row in
            let aid = "\(row["id"] ?? "")"
            let title = "\(row["title"] ?? "")"
            return VideoItem(
                id: "\(source.id):\(aid)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "A1", seed: aid),
                link: "https://anime1.me/?cat=\(aid)",
                sourceId: source.id,
                sourceName: source.name,
                year: "\(row["year"] ?? "")",
                status: "\(row["status"] ?? "连载")"
            )
        }
        return (cats, items, start + pageSize < filtered.count)
    }

    private func fetchAnime1Detail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let fetched = await fetchHtmlWithCfFallback(urlStr: item.link, referer: "https://anime1.me/") else { return (item, []) }
        guard let doc = try? SwiftSoup.parse(fetched.html, fetched.finalUrl) else { return (item, []) }
        let articles = (try? doc.select("article").array()) ?? []
        var eps: [VideoEpisode] = []
        for (idx, art) in articles.reversed().enumerated() {
            let title = (try? art.select("h2.entry-title a").first()?.text()) ?? "第\(idx + 1)话"
            let dataApi = (try? art.select("video[data-apireq]").first()?.attr("data-apireq")) ?? ""
            let epLink = (try? art.select("h2.entry-title a").first()?.attr("href")) ?? item.link
            let payload = !dataApi.isEmpty ? "anime1api://\(dataApi)" : epLink
            eps.append(VideoEpisode(index: idx, name: title, url: payload, group: "Anime1"))
        }
        return (item, eps)
    }

    private func resolveAnime1Streams(episode: VideoEpisode) async throws -> [PlayableStream] {
        if episode.url.hasPrefix("anime1api://") {
            let token = String(episode.url.dropFirst("anime1api://".count))
            guard let u = URL(string: "https://v.anime1.me/api") else { return [] }
            var req = URLRequest(url: u)
            req.httpMethod = "POST"
            req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
            req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
            req.setValue("https://anime1.me/", forHTTPHeaderField: "Referer")
            req.httpBody = "d=\(token)".data(using: .utf8)
            let (data, _) = try await session.data(for: req)
            if let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let sArr = root["s"] as? [[String: Any]] {
                return sArr.compactMap { s in
                    guard var src = s["src"] as? String else { return nil }
                    if src.hasPrefix("//") { src = "https:\(src)" }
                    guard let streamU = URL(string: src) else { return nil }
                    return PlayableStream(url: streamU, headers: ["User-Agent": BookSourceEngine.defaultUserAgent, "Referer": "https://anime1.me/"], quality: "Anime1 高清")
                }
            }
        }
        return []
    }

    // MARK: - ★ 引擎 7：智能通用 HTML 影视/动漫引擎（覆盖厂长/骚火/农民/瓜子/比特/奥特/独播/爱看/韩圈等）

    private func fetchGenericHtmlVodFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let host = (source.extSpec ?? source.baseUrl).trimmingCharacters(in: CharacterSet(charactersIn: " /"))
        let defaultCats = [
            VideoCategory(id: "1", name: "电影"),
            VideoCategory(id: "2", name: "剧集"),
            VideoCategory(id: "3", name: "综艺"),
            VideoCategory(id: "4", name: "动漫")
        ]
        var candidateUrls: [String] = []
        if let q = query?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty {
            let eq = BookSourceEngine.percentEncode(q, charset: "UTF-8")
            candidateUrls = [
                "\(host)/index.php/vod/search/page/\(page)/wd/\(eq).html",
                "\(host)/vodsearch/\(eq)----------\(page)---.html",
                "\(host)/search.php?searchword=\(eq)&page=\(page)",
                "\(host)/?s=\(eq)"
            ]
        } else if !categoryId.isEmpty {
            if categoryId.hasPrefix("http") {
                candidateUrls = [categoryId]
            } else {
                candidateUrls = [
                    "\(host)/index.php/vod/show/id/\(categoryId)/page/\(page).html",
                    "\(host)/vodshow/\(categoryId)--------\(page)---.html",
                    "\(host)/list/\(categoryId)-\(page).html",
                    host
                ]
            }
        } else {
            candidateUrls = [host, "\(host)/index.php/vod/show/id/1/page/\(page).html"]
        }

        for target in candidateUrls {
            guard let fetched = await fetchHtmlWithCfFallback(urlStr: target, referer: "\(host)/") else { continue }
            let (cats, items) = Self.parseGenericMacCmsHtmlList(html: fetched.html, baseUrl: fetched.finalUrl, source: source)
            if !items.isEmpty {
                return (cats.isEmpty ? defaultCats : cats, items, items.count >= 12)
            }
        }
        return (defaultCats, [], false)
    }

    private func fetchGenericHtmlVodDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let fetched = await fetchHtmlWithCfFallback(urlStr: item.link, referer: item.posterReferer ?? source.baseUrl) else {
            return (item, [])
        }
        var updated = item
        if let doc = try? SwiftSoup.parse(fetched.html, fetched.finalUrl),
           let desc = try? doc.select(".video-info-content, .module-info-introduction-content, .stui-content__desc, .vod_content, .detail-sketch, .yp_context").first()?.text(),
           !desc.isEmpty {
            updated.description = desc.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        var eps = Self.parseGenericMacCmsHtmlDetailEpisodes(html: fetched.html, baseUrl: fetched.finalUrl, startIndex: 0)
        // 如果页面同时包含网盘分享链接，一并展开！
        let shares = CloudDriveService.extractShareUrls(from: fetched.html)
        if !shares.isEmpty {
            let cloudEps = await CloudDriveService.shared.resolveShareUrlsToEpisodes(shareUrls: shares)
            eps.append(contentsOf: cloudEps)
        }
        return (updated, eps)
    }

    private static func parseGenericMacCmsHtmlList(html: String, baseUrl: String, source: VideoSource) -> ([VideoCategory], [VideoItem]) {
        guard let doc = try? SwiftSoup.parse(html, baseUrl) else { return ([], []) }

        // 自动提取导航分类
        var cats: [VideoCategory] = []
        var seenCat = Set<String>()
        let navLinks = (try? doc.select("nav a, .nav a, .navbar a, .stui-header__menu a, .top-nav a, .head-nav a").array()) ?? []
        for a in navLinks {
            let t = ((try? a.text()) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let href = (try? a.attr("href")) ?? ""
            guard t.count >= 2 && t.count <= 6,
                  !["首页", "主页", "登录", "注册", "留言", "排行", "热榜", "APP", "专题"].contains(t),
                  href.contains("/") else { continue }
            let full = BookSourceEngine.resolveUrl(base: baseUrl, relative: href)
            if full.hasPrefix("http") && seenCat.insert(t).inserted {
                cats.append(VideoCategory(id: full, name: t))
            }
            if cats.count >= 8 { break }
        }

        // 自动匹配主流影视模板卡片（Vfed / MacCMS / Stui / Conch / Btpl / Czzy）
        let cardSelectors = [
            ".module-poster-item", ".module-card-item", ".module-item",
            ".stui-vodlist__box", ".myui-vodlist__box", ".vodlist_item",
            ".bt_img ul li", "ul.v_list li", ".video-item", ".movie-item", "article.post"
        ]
        var cards: [Element] = []
        for sel in cardSelectors {
            if let matched = try? doc.select(sel).array(), matched.count >= 3 {
                cards = matched
                break
            }
        }
        var items: [VideoItem] = []
        var seen = Set<String>()
        for card in cards {
            let a = (try? card.select("a[title]").first()) ?? (try? card.select("a[href]").first())
            guard let linkEl = a else { continue }
            let href = (try? linkEl.attr("href")) ?? ""
            let fullLink = BookSourceEngine.resolveUrl(base: baseUrl, relative: href)
            let title = [
                (try? linkEl.attr("title")) ?? "",
                (try? card.select(".module-poster-item-title, .module-card-item-title, .title, h3, h4, .name").first()?.text()) ?? "",
                (try? linkEl.text()) ?? ""
            ].map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.first(where: { !$0.isEmpty }) ?? ""
            guard !title.isEmpty && fullLink.hasPrefix("http") && seen.insert(fullLink).inserted else { continue }

            let imgEl = (try? card.select("img").first()) ?? (try? card.select("[data-original], [data-src], [data-bg]").first())
            let rawPic = ["data-original", "data-src", "data-lazy-src", "data-bg", "src"]
                .compactMap { try? imgEl?.attr($0) }
                .first { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !$0.hasPrefix("data:image") } ?? ""
            let pic = rawPic.isEmpty ? nil : BookSourceEngine.resolveUrl(base: baseUrl, relative: rawPic)
            let note = (try? card.select(".module-item-note, .pic-text, .remarks, .jidi, span.tag").first()?.text())?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "高清"

            items.append(VideoItem(
                id: "\(source.id):\(Self.stableHash(fullLink))",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "VD", seed: fullLink),
                link: fullLink,
                posterUrl: (pic?.hasPrefix("http") == true) ? pic : nil,
                posterReferer: baseUrl,
                sourceId: source.id,
                sourceName: source.name,
                status: note.isEmpty ? "高清" : note
            ))
        }
        return (cats, items)
    }

    private static func parseGenericMacCmsHtmlDetailEpisodes(html: String, baseUrl: String, startIndex: Int) -> [VideoEpisode] {
        guard let doc = try? SwiftSoup.parse(html, baseUrl) else { return [] }
        let listSelectors = [
            ".module-play-list-content", ".stui-content__playlist", ".myui-content__list",
            ".paly_list_btn", ".play_list", "ul.play_list", ".playlist", ".ewave-playlist-content"
        ]
        var containers: [Element] = []
        for sel in listSelectors {
            if let matched = try? doc.select(sel).array(), !matched.isEmpty {
                containers = matched
                break
            }
        }
        let tabNames = ((try? doc.select(".module-tab-item, .nav-tabs li, .stui-pannel__head h3").array()) ?? [])
            .compactMap { try? $0.text().trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }

        var out: [VideoEpisode] = []
        var idx = startIndex
        for (cIdx, box) in containers.enumerated() {
            let group = cIdx < tabNames.count ? tabNames[cIdx] : "线路 \(cIdx + 1)"
            let links = (try? box.select("a[href]").array()) ?? []
            for a in links {
                let href = (try? a.attr("href")) ?? ""
                let full = BookSourceEngine.resolveUrl(base: baseUrl, relative: href)
                let title = ((try? a.text()) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                if full.hasPrefix("http") && !full.contains("javascript:") {
                    out.append(VideoEpisode(index: idx, name: title.isEmpty ? "第\(idx + 1)集" : title, url: full, group: group))
                    idx += 1
                }
            }
        }
        return out
    }

    // MARK: - ★ 引擎 8：TVBox JS & Mangayomi JS 适配

    private func fetchTvBoxJsFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let rawJson: String?
        if let q = query?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty {
            rawJson = await TvBoxJSRuntime.shared.runTvBoxJsAction(source: source, action: "search", arg1: q, arg2: "\(page)")
        } else if !categoryId.isEmpty {
            rawJson = await TvBoxJSRuntime.shared.runTvBoxJsAction(source: source, action: "category", arg1: categoryId, arg2: "\(page)")
        } else {
            rawJson = await TvBoxJSRuntime.shared.runTvBoxJsAction(source: source, action: "home")
        }
        guard let txt = rawJson, let d = txt.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return ([], [], false) }
        let cats: [VideoCategory] = (root["class"] as? [[String: Any]] ?? []).compactMap { c in
            let id = "\(c["type_id"] ?? "")", name = "\(c["type_name"] ?? "")"
            return (!id.isEmpty && !name.isEmpty) ? VideoCategory(id: id, name: name) : nil
        }
        let items = Self.mapStandardVodItems((root["list"] as? [[String: Any]]) ?? [], source: source)
        return (cats, items, items.count >= 12)
    }

    private func fetchTvBoxJsDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let rawJson = await TvBoxJSRuntime.shared.runTvBoxJsAction(source: source, action: "detail", arg1: item.link, arg2: item.title),
              let d = rawJson.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let list = root["list"] as? [[String: Any]],
              let first = list.first else { return (item, []) }
        var updated = item
        if let desc = first["vod_content"] as? String, !desc.isEmpty {
            updated.description = desc.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        }
        let pf = (first["vod_play_from"] as? String) ?? source.name
        let pu = (first["vod_play_url"] as? String) ?? ""
        return (updated, Self.parsePlayEpisodes(playFrom: pf, playUrl: pu))
    }

    private func fetchMangayomiJsFeed(source: VideoSource, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let method = (query?.isEmpty == false) ? "search" : "getPopular"
        guard let rawJson = await TvBoxJSRuntime.shared.runMangayomiAction(source: source, method: method, arg1: query ?? "", page: page),
              let d = rawJson.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let list = root["list"] as? [[String: Any]] else { return ([], [], false) }
        let items: [VideoItem] = list.compactMap { o in
            let title = (o["name"] as? String) ?? ""
            let link = (o["link"] as? String) ?? ""
            guard !title.isEmpty && !link.isEmpty else { return nil }
            let pic = o["imageUrl"] as? String
            return VideoItem(
                id: "\(source.id):\(Self.stableHash(link))",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "MG", seed: link),
                link: link,
                posterUrl: (pic?.hasPrefix("http") == true) ? pic : nil,
                posterReferer: source.baseUrl,
                sourceId: source.id,
                sourceName: source.name,
                status: "JS 扩展"
            )
        }
        return ([VideoCategory(id: "popular", name: "热门")], items, (root["hasNextPage"] as? Bool) ?? false)
    }

    private func fetchMangayomiJsDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let rawJson = await TvBoxJSRuntime.shared.runMangayomiAction(source: source, method: "getDetail", arg1: item.link),
              let d = rawJson.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return (item, []) }
        var updated = item
        if let desc = root["description"] as? String, !desc.isEmpty { updated.description = desc }
        let chList = (root["chapters"] as? [[String: Any]]) ?? []
        let eps = chList.enumerated().map { idx, c in
            VideoEpisode(
                index: idx,
                name: (c["name"] as? String) ?? "第\(idx + 1)集",
                url: (c["url"] as? String) ?? "",
                group: (c["scanlator"] as? String) ?? "主线路"
            )
        }
        return (updated, eps)
    }

    // MARK: - ★ 引擎 9：AppGet / AppQi (`csp_AppGet` / `csp_AppQi` AES-128-CBC 蓝光客户端)

    private struct AppGetConfig {
        let host: String
        let key: String
        let iv: String
        let apiPrefix: String
        let initAction: String
        let ua: String
    }

    private func resolveAppGetConfig(for source: VideoSource) async -> AppGetConfig? {
        guard let raw = source.extSpec, let d = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return nil }
        let key = (obj["dataKey"] as? String) ?? ""
        let iv = (obj["dataIv"] as? String) ?? key
        guard key.count == 16, iv.count == 16 else { return nil }
        let isQi = source.apiUrl.lowercased().contains("appqi")
        let prefix = isQi ? "qijiappapi.index" : "getappapi.index"
        let initAct = (obj["init"] as? String) ?? (isQi ? "initV122" : "initV119")
        let ua = (obj["ua"] as? String) ?? "okhttp/3.12.11"

        if let cachedHost = appGetResolvedHostCache[source.id], !cachedHost.isEmpty {
            return AppGetConfig(host: cachedHost, key: key, iv: iv, apiPrefix: prefix, initAction: initAct, ua: ua)
        }
        var host = ((obj["url"] as? String) ?? "").trimmingCharacters(in: CharacterSet(charactersIn: " /"))
        if host.isEmpty, let siteTxtUrl = obj["site"] as? String, let u = URL(string: BookSourceEngine.normalizeUrl(siteTxtUrl)) {
            if let (txtData, _) = try? await session.data(from: u) {
                host = String(decoding: txtData, as: UTF8.self)
                    .components(separatedBy: .newlines)
                    .map { $0.trimmingCharacters(in: CharacterSet(charactersIn: " /\r\n")) }
                    .first { $0.hasPrefix("http") } ?? ""
            }
        }
        guard host.hasPrefix("http") else { return nil }
        appGetResolvedHostCache[source.id] = host
        return AppGetConfig(host: host, key: key, iv: iv, apiPrefix: prefix, initAction: initAct, ua: ua)
    }

    private func appGetPost(_ cfg: AppGetConfig, action: String, form: [String: String]) async throws -> [String: Any] {
        guard let url = URL(string: "\(cfg.host)/api.php/\(cfg.apiPrefix)/\(action)") else { return [:] }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 12
        req.setValue(cfg.ua, forHTTPHeaderField: "User-Agent")
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        let body = form.map { k, v in
            "\(BookSourceEngine.percentEncode(k, charset: "UTF-8"))=\(BookSourceEngine.percentEncode(v, charset: "UTF-8"))"
        }.joined(separator: "&")
        req.httpBody = Data(body.utf8)

        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [:] }
        if let encData = root["data"] as? String, !encData.isEmpty,
           let plain = Self.aesCbcDecryptBase64(encData, key: cfg.key, iv: cfg.iv),
           let pd = plain.data(using: .utf8),
           let decoded = try? JSONSerialization.jsonObject(with: pd) as? [String: Any] {
            return decoded
        }
        return (root["data"] as? [String: Any]) ?? root
    }

    private func fetchAppGetFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        guard let cfg = await resolveAppGetConfig(for: source) else { return ([], [], false) }
        var cats: [VideoCategory] = []
        if page == 1 && (query ?? "").isEmpty {
            if let initObj = try? await appGetPost(cfg, action: cfg.initAction, form: [:]) {
                cats = ((initObj["type_list"] as? [[String: Any]]) ?? []).compactMap { t in
                    let id = "\(t["type_id"] ?? "")", name = "\(t["type_name"] ?? "")"
                    return (!id.isEmpty && !name.isEmpty && name != "全部") ? VideoCategory(id: id, name: name) : nil
                }
            }
        }
        let respObj: [String: Any]
        let rawList: [[String: Any]]
        if let q = query?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty {
            respObj = try await appGetPost(cfg, action: "searchList", form: ["keywords": q, "type_id": "0", "page": "\(page)"])
            rawList = (respObj["search_list"] as? [[String: Any]]) ?? (respObj["list"] as? [[String: Any]]) ?? []
        } else {
            let tid = categoryId.isEmpty ? (cats.first?.id ?? "1") : categoryId
            respObj = try await appGetPost(cfg, action: "typeFilterVodList", form: [
                "type_id": tid, "page": "\(page)", "class": "全部", "area": "全部", "lang": "全部", "year": "全部", "sort": "最新"
            ])
            rawList = (respObj["recommend_list"] as? [[String: Any]]) ?? (respObj["list"] as? [[String: Any]]) ?? []
        }
        let items = Self.mapStandardVodItems(rawList, source: source)
        return (cats, items, items.count >= 15)
    }

    private func fetchAppGetDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let cfg = await resolveAppGetConfig(for: source) else { return (item, []) }
        let d = try await appGetPost(cfg, action: "vodDetail", form: ["vod_id": item.link])
        let playList = (d["vod_play_list"] as? [[String: Any]]) ?? []
        var eps: [VideoEpisode] = [], idx = 0
        for line in playList {
            let pInfo = (line["player_info"] as? [String: Any]) ?? [:]
            let gName = ((pInfo["show"] as? String) ?? (pInfo["from"] as? String) ?? "蓝光线路").trimmingCharacters(in: .whitespacesAndNewlines)
            let parseApi = (pInfo["parse"] as? String) ?? ""
            for uObj in (line["urls"] as? [[String: Any]]) ?? [] {
                let name = (uObj["name"] as? String) ?? "第\(idx + 1)集"
                let rawU = (uObj["url"] as? String) ?? ""
                let token = (uObj["token"] as? String) ?? ""
                let direct = (rawU.hasPrefix("http") && Self.isDirectPlayableMediaUrl(rawU.lowercased())) ? rawU : nil
                let payload = direct ?? "\(parseApi)|||\(rawU)|||\(token)"
                eps.append(VideoEpisode(index: idx, name: name, url: payload, group: gName.isEmpty ? "蓝光线路" : gName, directStreamUrl: direct))
                idx += 1
            }
        }
        var updated = item
        if let vod = d["vod"] as? [String: Any], let content = vod["vod_content"] as? String, !content.isEmpty {
            updated.description = content.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        }
        return (updated, eps)
    }

    private func resolveAppGetStream(episode: VideoEpisode, source: VideoSource) async throws -> PlayableStream? {
        if let direct = episode.directStreamUrl, let u = URL(string: BookSourceEngine.normalizeUrl(direct)) {
            return PlayableStream(url: u, headers: ["User-Agent": BookSourceEngine.defaultUserAgent], quality: "蓝光直链")
        }
        guard let cfg = await resolveAppGetConfig(for: source) else { return nil }
        let parts = episode.url.components(separatedBy: "|||")
        guard parts.count >= 2 else { return nil }
        let parseApi = parts[0], rawUrl = parts[1], token = parts.count > 2 ? parts[2] : ""
        let encUrl = Self.aesCbcEncryptToBase64(rawUrl, key: cfg.key, iv: cfg.iv) ?? rawUrl
        let res = try await appGetPost(cfg, action: "vodParse", form: ["parse_api": parseApi, "url": encUrl, "token": token])
        if let jsonStr = res["json"] as? String, let jd = jsonStr.data(using: .utf8),
           let jObj = try? JSONSerialization.jsonObject(with: jd) as? [String: Any],
           let uStr = jObj["url"] as? String, let u = URL(string: BookSourceEngine.normalizeUrl(uStr)) {
            return PlayableStream(url: u, headers: ["User-Agent": BookSourceEngine.defaultUserAgent], quality: "蓝光秒播")
        }
        if let uStr = res["url"] as? String, uStr.hasPrefix("http"), let u = URL(string: BookSourceEngine.normalizeUrl(uStr)) {
            return PlayableStream(url: u, headers: ["User-Agent": BookSourceEngine.defaultUserAgent], quality: "蓝光秒播")
        }
        return nil
    }

    // MARK: - ★ 引擎 10：巴士动漫 (`csp_Dm84Guard` / `csp_AnimeBashi`)

    private func fetchDm84Feed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let cats = [
            VideoCategory(id: "1", name: "国产动漫"),
            VideoCategory(id: "2", name: "日本动漫"),
            VideoCategory(id: "3", name: "欧美动漫"),
            VideoCategory(id: "4", name: "动漫电影")
        ]
        let base = "https://dm84.net"
        let targetStr: String
        if let q = query?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty {
            let eq = BookSourceEngine.percentEncode(q, charset: "UTF-8")
            targetStr = "\(base)/s----------\(page)---.html?wd=\(eq)"
        } else {
            let cid = categoryId.isEmpty ? "2" : categoryId
            targetStr = "\(base)/list-\(cid)-\(page).html"
        }
        guard let fetched = await fetchHtmlWithCfFallback(urlStr: targetStr, referer: "\(base)/"),
              let doc = try? SwiftSoup.parse(fetched.html, base) else { return (cats, [], false) }
        let cards = (try? doc.select("ul.v_list li, .item").array()) ?? []
        var items: [VideoItem] = [], seen = Set<String>()
        for li in cards {
            guard let a = try? li.select("a.title, a[href*='/v/']").first() else { continue }
            let href = (try? a.attr("href")) ?? ""
            let fullLink = BookSourceEngine.resolveUrl(base: base, relative: href)
            let title = ((try? a.attr("title"))?.isEmpty == false ? (try? a.attr("title")) : (try? a.text()))?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !title.isEmpty && !fullLink.isEmpty && seen.insert(fullLink).inserted else { continue }
            let pic = (try? li.select("a.item[data-bg], img").first()?.attr("data-bg"))
                ?? (try? li.select("img").first()?.attr("data-src"))
                ?? (try? li.select("img").first()?.attr("src")) ?? ""
            let resolvedPic = BookSourceEngine.resolveUrl(base: base, relative: pic)
            let sub = (try? li.select(".desc, span").first()?.text())?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "动漫"
            items.append(VideoItem(
                id: "\(source.id):\(Self.stableHash(fullLink))",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "DM", seed: fullLink),
                link: fullLink,
                posterUrl: resolvedPic.hasPrefix("http") ? resolvedPic : nil,
                posterReferer: "\(base)/",
                sourceId: source.id,
                sourceName: source.name,
                status: sub
            ))
        }
        return (cats, items, items.count >= 12)
    }

    private func fetchDm84Detail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let fetched = await fetchHtmlWithCfFallback(urlStr: item.link, referer: "https://dm84.net/"),
              let doc = try? SwiftSoup.parse(fetched.html, item.link) else { return (item, []) }
        let lists = (try? doc.select("ul.play_list").array()) ?? []
        var eps: [VideoEpisode] = [], idx = 0
        for (lIdx, ul) in lists.enumerated() {
            for a in (try? ul.select("a").array()) ?? [] {
                let href = (try? a.attr("href")) ?? ""
                let name = (try? a.text())?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "第\(idx + 1)集"
                let full = BookSourceEngine.resolveUrl(base: item.link, relative: href)
                if full.hasPrefix("http") {
                    eps.append(VideoEpisode(index: idx, name: name, url: full, group: "线路 \(lIdx + 1)"))
                    idx += 1
                }
            }
        }
        var updated = item
        if let intro = try? doc.select(".p_txt, .intro").first()?.text(), !intro.isEmpty { updated.description = intro }
        return (updated, eps)
    }

    // MARK: - 直播源引擎（修复 TXT `#` 多线路拆分 + 移除 180 条静默截断）

    private func fetchLiveFeed(source: VideoSource, categoryId: String, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let cached: (categories: [VideoCategory], items: [VideoItem])
        if let hit = liveCache[source.id], !hit.items.isEmpty {
            cached = hit
        } else {
            guard let url = URL(string: BookSourceEngine.normalizeUrl(source.apiUrl)) else { return ([], [], false) }
            var req = URLRequest(url: url)
            req.timeoutInterval = 15
            let ua = (source.userAgent?.isEmpty == false) ? source.userAgent! : "okhttp/5.3.2"
            req.setValue(ua, forHTTPHeaderField: "User-Agent")
            let (data, _) = try await session.data(for: req)
            let raw = String(decoding: data, as: UTF8.self)
            let parsedItems = Self.parseLiveAnyFormat(raw: raw, source: source)
            var groupOrder: [String] = [], seenG = Set<String>()
            for it in parsedItems where !it.status.isEmpty && seenG.insert(it.status).inserted {
                groupOrder.append(it.status)
            }
            let cats = groupOrder.map { VideoCategory(id: $0, name: $0) }
            cached = (cats, parsedItems)
            liveCache[source.id] = cached
        }

        var items = cached.items
        if let q = query?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty {
            items = items.filter { $0.title.localizedCaseInsensitiveContains(q) || $0.status.localizedCaseInsensitiveContains(q) }
        } else if !categoryId.isEmpty {
            items = items.filter { $0.status == categoryId }
        }
        return (cached.categories, items, false)
    }

    static func parseLiveAnyFormat(raw: String, source: VideoSource) -> [VideoItem] {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "\u{FEFF}", with: "")
        if (trimmed.hasPrefix("[") || trimmed.hasPrefix("{")),
           let data = trimmed.data(using: .utf8),
           let json = try? JSONSerialization.jsonObject(with: data) {
            var out: [VideoItem] = []
            let groups: [[String: Any]]
            if let arr = json as? [[String: Any]] { groups = arr }
            else if let dict = json as? [String: Any], let arr = (dict["lives"] ?? dict["data"] ?? dict["channels"]) as? [[String: Any]] { groups = arr }
            else { groups = [] }
            for g in groups {
                let gName = (g["group"] as? String) ?? (g["name"] as? String) ?? "直播频道"
                if let channels = g["channels"] as? [[String: Any]] {
                    for ch in channels {
                        let title = (ch["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                        let urls = ((ch["urls"] as? [String]) ?? ((ch["url"] as? String).map { [$0] } ?? [])).filter { $0.hasPrefix("http") }
                        guard !title.isEmpty, !urls.isEmpty else { continue }
                        let joined = urls.joined(separator: "#")
                        out.append(VideoItem(
                            id: "\(source.id):\(Self.stableHash("\(title)|\(urls[0])"))",
                            title: title,
                            catalogCode: BookSourceEngine.catalogCode(prefix: "LV", seed: "\(title)|\(urls[0])"),
                            link: joined,
                            posterUrl: ch["logo"] as? String,
                            sourceId: source.id,
                            sourceName: source.name,
                            status: gName
                        ))
                    }
                } else if let u = g["url"] as? String, u.hasPrefix("http") {
                    let title = (g["name"] as? String) ?? "频道 \(out.count + 1)"
                    out.append(VideoItem(
                        id: "\(source.id):\(Self.stableHash("\(title)|\(u)"))",
                        title: title,
                        catalogCode: BookSourceEngine.catalogCode(prefix: "LV", seed: "\(title)|\(u)"),
                        link: u,
                        posterUrl: g["logo"] as? String,
                        sourceId: source.id,
                        sourceName: source.name,
                        status: gName
                    ))
                }
            }
            if !out.isEmpty { return out }
        }

        let lines = trimmed.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        var out: [VideoItem] = []
        var currentGroup = "直播频道"
        var pendingTitle = ""
        var pendingLogo: String? = nil
        var pendingGroup: String? = nil

        for line in lines {
            if line.contains(",#genre#") {
                currentGroup = line.components(separatedBy: ",").first?.trimmingCharacters(in: .whitespaces) ?? "直播频道"
            } else if line.hasPrefix("#EXTINF:") {
                pendingTitle = line.components(separatedBy: ",").last?.trimmingCharacters(in: .whitespaces) ?? ""
                pendingGroup = Self.extractQuotedAttr(in: line, key: "group-title")
                pendingLogo = Self.extractQuotedAttr(in: line, key: "tvg-logo")
            } else if line.hasPrefix("http://") || line.hasPrefix("https://") {
                let group = (pendingGroup?.isEmpty == false) ? pendingGroup! : currentGroup
                let title = pendingTitle.isEmpty ? "频道 \(out.count + 1)" : pendingTitle
                if !group.contains("更新时间") && !title.contains("更新时间") {
                    out.append(VideoItem(
                        id: "\(source.id):\(Self.stableHash("\(title)|\(line)"))",
                        title: title,
                        catalogCode: BookSourceEngine.catalogCode(prefix: "LV", seed: "\(title)|\(line)"),
                        link: line,
                        posterUrl: (pendingLogo?.hasPrefix("http") == true) ? pendingLogo : nil,
                        sourceId: source.id,
                        sourceName: source.name,
                        status: group
                    ))
                }
                pendingTitle = ""
                pendingLogo = nil
                pendingGroup = nil
            } else if !line.hasPrefix("#"), let comma = line.firstIndex(of: ",") {
                let title = String(line[..<comma]).trimmingCharacters(in: .whitespaces)
                let rawRight = String(line[line.index(after: comma)...]).trimmingCharacters(in: .whitespaces)
                // 正确按 `#` 拆出多备线，过滤有效 http 链接
                let validUrls = rawRight.components(separatedBy: "#")
                    .map { $0.components(separatedBy: "$").first?.trimmingCharacters(in: .whitespaces) ?? "" }
                    .filter { $0.hasPrefix("http://") || $0.hasPrefix("https://") }
                if let first = validUrls.first {
                    let joined = validUrls.joined(separator: "#")
                    out.append(VideoItem(
                        id: "\(source.id):\(Self.stableHash("\(title)|\(first)"))",
                        title: title,
                        catalogCode: BookSourceEngine.catalogCode(prefix: "LV", seed: "\(title)|\(first)"),
                        link: joined,
                        sourceId: source.id,
                        sourceName: source.name,
                        status: currentGroup
                    ))
                }
            }
        }
        return out
    }

    private static func extractQuotedAttr(in line: String, key: String) -> String? {
        let token = "\(key)=\""
        guard let r1 = line.range(of: token),
              let r2 = line.range(of: "\"", range: r1.upperBound..<line.endIndex) else { return nil }
        let val = String(line[r1.upperBound..<r2.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
        return val.isEmpty ? nil : val
    }

    // MARK: - B站原生点播引擎

    private func loadBiliCategories(for source: VideoSource) async -> [VideoCategory] {
        var jsonUrl: String? = nil
        if let ext = source.extSpec?.trimmingCharacters(in: .whitespacesAndNewlines), !ext.isEmpty {
            if ext.hasPrefix("http") { jsonUrl = ext }
            else if ext.hasPrefix("{"), let d = ext.data(using: .utf8),
                    let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                    let j = obj["json"] as? String, j.hasPrefix("http") { jsonUrl = j }
        }
        if let uStr = jsonUrl {
            for cand in Self.expandCdnMirrors(uStr) {
                guard let u = URL(string: BookSourceEngine.normalizeUrl(cand)) else { continue }
                var req = URLRequest(url: u)
                req.timeoutInterval = 8
                req.setValue("okhttp/3.15", forHTTPHeaderField: "User-Agent")
                if let (data, resp) = try? await session.data(for: req),
                   (resp as? HTTPURLResponse)?.statusCode == 200 {
                    let clean = Self.sanitizeJsonControlCharsInStrings(String(decoding: data, as: UTF8.self))
                    if let cd = clean.data(using: .utf8),
                       let obj = try? JSONSerialization.jsonObject(with: cd) as? [String: Any],
                       let cls = obj["class"] as? [[String: Any]] {
                        let parsed = cls.compactMap { c -> VideoCategory? in
                            let tid = "\(c["type_id"] ?? "")".trimmingCharacters(in: .whitespacesAndNewlines)
                            let tname = "\(c["type_name"] ?? "")".trimmingCharacters(in: .whitespacesAndNewlines)
                            if tid.isEmpty || tname.isEmpty || tid == "peizhi" || tname.contains("配置") { return nil }
                            return VideoCategory(id: tid, name: tname)
                        }
                        if !parsed.isEmpty { return parsed }
                    }
                }
            }
        }
        let han = source.name.unicodeScalars.filter { $0.value >= 0x4E00 && $0.value <= 0x9FFF }
        let baseKw = String(String.UnicodeScalarView(han))
        let fallback = baseKw.isEmpty ? "纪录片超清" : baseKw
        return [
            VideoCategory(id: "\(fallback) 超清", name: fallback),
            VideoCategory(id: "纪录片超清", name: "纪录片"),
            VideoCategory(id: "电影解说 4K", name: "电影解说"),
            VideoCategory(id: "演唱会现场 4K", name: "演唱会")
        ]
    }

    private func fetchBiliFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let cats = (query == nil || query?.isEmpty == true) ? await loadBiliCategories(for: source) : []
        let kw: String
        if let q = query?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty { kw = q }
        else if !categoryId.isEmpty { kw = categoryId }
        else { kw = cats.first?.id ?? "纪录片超清" }

        let eq = BookSourceEngine.percentEncode(kw, charset: "UTF-8")
        guard let url = URL(string: "https://api.bilibili.com/x/web-interface/wbi/search/type?search_type=video&keyword=\(eq)&page=\(page)") else {
            return (cats, [], false)
        }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.bilibili.com/", forHTTPHeaderField: "Referer")
        req.setValue("buvid3=infoc;", forHTTPHeaderField: "Cookie")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any],
              let list = d["result"] as? [[String: Any]] else { return (cats, [], false) }

        let items: [VideoItem] = list.compactMap { o in
            let bvid = (o["bvid"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let rawTitle = (o["title"] as? String) ?? ""
            let title = rawTitle.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
                .replacingOccurrences(of: "&amp;", with: "&")
                .replacingOccurrences(of: "&quot;", with: "\"")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            guard !bvid.isEmpty && !title.isEmpty else { return nil }
            let rawPic = (o["pic"] as? String) ?? ""
            let pic = rawPic.hasPrefix("//") ? "https:\(rawPic)" : rawPic
            return VideoItem(
                id: "\(source.id):\(bvid)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "BL", seed: bvid),
                link: bvid,
                posterUrl: pic.hasPrefix("http") ? pic : nil,
                posterReferer: "https://www.bilibili.com/",
                sourceId: source.id,
                sourceName: source.name,
                status: (o["duration"] as? String) ?? "高清",
                director: (o["author"] as? String) ?? "",
                description: (o["description"] as? String) ?? ""
            )
        }
        return (cats, items, items.count >= 15)
    }

    private func fetchBiliDetail(item: VideoItem) async throws -> (VideoItem, [VideoEpisode]) {
        guard let url = URL(string: "https://api.bilibili.com/x/player/pagelist?bvid=\(item.link)") else { return (item, []) }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.bilibili.com/", forHTTPHeaderField: "Referer")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = root["data"] as? [[String: Any]] else { return (item, []) }
        let eps = list.enumerated().map { idx, p -> VideoEpisode in
            let cid = "\(p["cid"] ?? "")"
            let part = (p["part"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "第 \(idx + 1) P"
            return VideoEpisode(index: idx, name: part.isEmpty ? "第 \(idx + 1) P" : part, url: "\(item.link)|\(cid)", group: "B站高清")
        }
        return (item, eps)
    }

    private func resolveBiliStreams(episode: VideoEpisode) async throws -> [PlayableStream] {
        let parts = episode.url.components(separatedBy: "|")
        guard parts.count >= 2 else { return [] }
        guard let url = URL(string: "https://api.bilibili.com/x/player/playurl?bvid=\(parts[0])&cid=\(parts[1])&qn=80&fnval=1&platform=html5&high_quality=1") else { return [] }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.bilibili.com/", forHTTPHeaderField: "Referer")
        req.setValue("buvid3=infoc;", forHTTPHeaderField: "Cookie")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any],
              let durls = d["durl"] as? [[String: Any]],
              let streamStr = durls.first?["url"] as? String,
              let streamUrl = URL(string: streamStr) else { return [] }
        return [PlayableStream(url: streamUrl, headers: ["User-Agent": BookSourceEngine.defaultUserAgent, "Referer": "https://www.bilibili.com/"], quality: "B站高清")]
    }

    // MARK: - 豆瓣热播榜

    private func fetchDoubanFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let cats = [
            VideoCategory(id: "movie_showing", name: "院线热映"),
            VideoCategory(id: "movie_hot_gaia", name: "热门电影"),
            VideoCategory(id: "tv_hot", name: "热门剧集"),
            VideoCategory(id: "tv_animation", name: "热门动漫"),
            VideoCategory(id: "tv_variety_show", name: "热门综艺")
        ]
        if let q = query, !q.isEmpty { return (cats, [], false) }
        let colId = categoryId.isEmpty ? "movie_showing" : categoryId
        let start = (page - 1) * 18
        guard let url = URL(string: "https://m.douban.com/rexxar/api/v2/subject_collection/\(colId)/items?start=\(start)&count=18") else { return (cats, [], false) }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://m.douban.com/", forHTTPHeaderField: "Referer")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = root["subject_collection_items"] as? [[String: Any]] else { return (cats, [], false) }
        let items: [VideoItem] = list.compactMap { o in
            let id = "\(o["id"] ?? "")"
            let title = (o["title"] as? String) ?? ""
            guard !id.isEmpty && !title.isEmpty else { return nil }
            let pic = (o["cover"] as? [String: Any])?["url"] as? String
            let rating = (o["rating"] as? [String: Any])?["value"] as? Double ?? 0
            return VideoItem(
                id: "\(source.id):\(id)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "DB", seed: id),
                link: id,
                posterUrl: pic,
                posterReferer: "https://m.douban.com/",
                sourceId: source.id,
                sourceName: source.name,
                year: (o["year"] as? String) ?? "",
                status: rating > 0 ? String(format: "豆瓣 %.1f", rating) : "热播",
                description: (o["card_subtitle"] as? String) ?? ""
            )
        }
        return (cats, items, items.count >= 18)
    }

    // MARK: - 苹果 CMS JSON / XML / T4 / AppYsV2 / 增强型 XBPQ

    private static func mapStandardVodItems(_ list: [[String: Any]], source: VideoSource) -> [VideoItem] {
        list.compactMap { o in
            let vid = "\(o["vod_id"] ?? "")".trimmingCharacters(in: .whitespacesAndNewlines)
            let title = "\(o["vod_name"] ?? "")".trimmingCharacters(in: .whitespacesAndNewlines)
            guard !vid.isEmpty && !title.isEmpty else { return nil }
            let pic = (o["vod_pic"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
            let remarks = (o["vod_remarks"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let typeName = (o["type_name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return VideoItem(
                id: "\(source.id):\(vid)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "VD", seed: "\(source.id)|\(vid)"),
                link: vid,
                posterUrl: (pic?.hasPrefix("http") == true) ? pic : nil,
                posterReferer: source.baseUrl.hasPrefix("http") ? source.baseUrl : nil,
                sourceId: source.id,
                sourceName: source.name,
                year: String("\(o["vod_year"] ?? "")".prefix(4)),
                status: remarks.isEmpty ? (typeName.isEmpty ? "正片" : typeName) : remarks,
                director: (o["vod_director"] as? String) ?? "",
                genres: typeName.isEmpty ? [] : [typeName],
                description: (o["vod_content"] as? String)?.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression) ?? ""
            )
        }
    }

    private func fetchMacCmsOrT4Feed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let base = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let sep = base.contains("?") ? "&" : "?"
        let reqUrlStr: String
        if source.kind == .tvboxT4 {
            if let q = query, !q.isEmpty { reqUrlStr = "\(base)\(sep)wd=\(BookSourceEngine.percentEncode(q, charset: "UTF-8"))&pg=\(page)" }
            else if !categoryId.isEmpty { reqUrlStr = "\(base)\(sep)ac=list&t=\(categoryId)&pg=\(page)" }
            else { reqUrlStr = "\(base)\(sep)ac=list&pg=\(page)" }
        } else {
            if let q = query, !q.isEmpty { reqUrlStr = "\(base)\(sep)ac=videolist&wd=\(BookSourceEngine.percentEncode(q, charset: "UTF-8"))&pg=\(page)" }
            else if !categoryId.isEmpty { reqUrlStr = "\(base)\(sep)ac=videolist&t=\(categoryId)&pg=\(page)" }
            else { reqUrlStr = "\(base)\(sep)ac=videolist&pg=\(page)" }
        }
        guard let url = URL(string: BookSourceEngine.normalizeUrl(reqUrlStr)) else { return ([], [], false) }
        var req = URLRequest(url: url)
        req.setValue("okhttp/3.15", forHTTPHeaderField: "User-Agent")
        let (data, _) = try await session.data(for: req)
        let text = Self.sanitizeJsonControlCharsInStrings(String(decoding: data, as: UTF8.self))
        guard let jsonData = text.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: jsonData) as? [String: Any] else { return ([], [], false) }
        let cats: [VideoCategory] = (root["class"] as? [[String: Any]] ?? []).compactMap { c in
            let tid = "\(c["type_id"] ?? "")".trimmingCharacters(in: .whitespacesAndNewlines)
            let tname = "\(c["type_name"] ?? "")".trimmingCharacters(in: .whitespacesAndNewlines)
            return (!tid.isEmpty && !tname.isEmpty) ? VideoCategory(id: tid, name: tname) : nil
        }
        let pageCount = (root["pagecount"] as? Int) ?? Int("\(root["pagecount"] ?? "1")") ?? 1
        let items = Self.mapStandardVodItems((root["list"] as? [[String: Any]]) ?? [], source: source)
        return (cats, items, page < pageCount)
    }

    private func fetchMacCmsOrT4Detail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        let base = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let sep = base.contains("?") ? "&" : "?"
        let detailUrlStr = source.kind == .tvboxT4 ? "\(base)\(sep)ac=detail&ids=\(item.link)" : "\(base)\(sep)ac=videolist&ids=\(item.link)"
        guard let url = URL(string: BookSourceEngine.normalizeUrl(detailUrlStr)) else { return (item, []) }
        var req = URLRequest(url: url)
        req.setValue("okhttp/3.15", forHTTPHeaderField: "User-Agent")
        let (data, _) = try await session.data(for: req)
        let text = Self.sanitizeJsonControlCharsInStrings(String(decoding: data, as: UTF8.self))
        guard let jsonData = text.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: jsonData) as? [String: Any],
              let first = (root["list"] as? [[String: Any]])?.first else { return (item, []) }
        var updated = item
        if let content = first["vod_content"] as? String, !content.isEmpty {
            updated.description = content.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        }
        let pf = (first["vod_play_from"] as? String) ?? ""
        let pu = (first["vod_play_url"] as? String) ?? ""
        return (updated, Self.parsePlayEpisodes(playFrom: pf, playUrl: pu))
    }

    private func fetchMacCmsXmlFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let base = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let sep = base.contains("?") ? "&" : "?"
        let urlStr: String
        if let q = query, !q.isEmpty { urlStr = "\(base)\(sep)ac=videolist&wd=\(BookSourceEngine.percentEncode(q, charset: "UTF-8"))&pg=\(page)" }
        else if !categoryId.isEmpty { urlStr = "\(base)\(sep)ac=videolist&t=\(categoryId)&pg=\(page)" }
        else { urlStr = "\(base)\(sep)ac=videolist&pg=\(page)" }
        guard let url = URL(string: BookSourceEngine.normalizeUrl(urlStr)) else { return ([], [], false) }
        let (data, _) = try await session.data(from: url)
        guard let doc = try? SwiftSoup.parse(String(decoding: data, as: UTF8.self), "", Parser.xmlParser()) else { return ([], [], false) }
        let cats: [VideoCategory] = ((try? doc.select("class ty").array()) ?? []).compactMap { el in
            let id = (try? el.attr("id")) ?? "", name = (try? el.text()) ?? ""
            return (!id.isEmpty && !name.isEmpty) ? VideoCategory(id: id, name: name) : nil
        }
        let items: [VideoItem] = ((try? doc.select("list video").array()) ?? []).compactMap { v in
            let vid = (try? v.select("id").first()?.text()) ?? "", title = (try? v.select("name").first()?.text()) ?? ""
            guard !vid.isEmpty && !title.isEmpty else { return nil }
            let pic = try? v.select("pic").first()?.text()
            return VideoItem(
                id: "\(source.id):\(vid)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "XML", seed: vid),
                link: vid,
                posterUrl: (pic?.hasPrefix("http") == true) ? pic : nil,
                sourceId: source.id,
                sourceName: source.name,
                year: (try? v.select("year").first()?.text()) ?? "",
                status: (try? v.select("note").first()?.text()) ?? "正片",
                description: (try? v.select("des").first()?.text()) ?? ""
            )
        }
        let pageCount = Int((try? doc.select("list").first()?.attr("pagecount")) ?? "1") ?? 1
        return (cats, items, page < pageCount)
    }

    private func fetchMacCmsXmlDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        let base = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let sep = base.contains("?") ? "&" : "?"
        guard let url = URL(string: BookSourceEngine.normalizeUrl("\(base)\(sep)ac=videolist&ids=\(item.link)")) else { return (item, []) }
        let (data, _) = try await session.data(from: url)
        guard let doc = try? SwiftSoup.parse(String(decoding: data, as: UTF8.self), "", Parser.xmlParser()),
              let v = try? doc.select("video").first() else { return (item, []) }
        var flags: [String] = [], blocks: [String] = []
        for dd in ((try? v.select("dl dd").array()) ?? []) {
            flags.append((try? dd.attr("flag")) ?? "线路")
            blocks.append((try? dd.text()) ?? "")
        }
        return (item, Self.parsePlayEpisodes(playFrom: flags.joined(separator: "$$$"), playUrl: blocks.joined(separator: "$$$")))
    }

    private func fetchAppYsV2Feed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let rootApi = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        var cats: [VideoCategory] = []
        if page == 1 && (query ?? "").isEmpty, let navUrl = URL(string: "\(rootApi)/nav"),
           let (d, _) = try? await session.data(from: navUrl),
           let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
           let list = (obj["list"] ?? obj["data"]) as? [[String: Any]] {
            cats = list.compactMap { c in
                let id = "\(c["type_id"] ?? "")", name = "\(c["type_name"] ?? "")"
                return (!id.isEmpty && !name.isEmpty) ? VideoCategory(id: id, name: name) : nil
            }
        }
        let targetUrlStr = (query?.isEmpty == false)
            ? "\(rootApi)/search?text=\(BookSourceEngine.percentEncode(query!, charset: "UTF-8"))&pg=\(page)"
            : "\(rootApi)/video?tid=\(categoryId.isEmpty ? (cats.first?.id ?? "1") : categoryId)&pg=\(page)"
        guard let url = URL(string: BookSourceEngine.normalizeUrl(targetUrlStr)) else { return (cats, [], false) }
        let (data, _) = try await session.data(from: url)
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return (cats, [], false) }
        let rawList = (obj["list"] as? [[String: Any]]) ?? (obj["data"] as? [[String: Any]]) ?? []
        return (cats, Self.mapStandardVodItems(rawList, source: source), rawList.count >= 12)
    }

    private func fetchAppYsV2Detail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        let rootApi = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let url = URL(string: "\(rootApi)/video_detail?id=\(item.link)") else { return (item, []) }
        let (data, _) = try await session.data(from: url)
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = obj["data"] as? [String: Any] else { return (item, []) }
        var episodes: [VideoEpisode] = [], idx = 0
        for g in (d["vod_url_with_player"] as? [[String: Any]]) ?? [] {
            let gName = (g["name"] as? String) ?? "线路"
            for entry in ((g["url"] as? String) ?? "").components(separatedBy: "#") where !entry.isEmpty {
                let parts = entry.components(separatedBy: "$")
                let epUrl = parts.count > 1 ? parts[1] : entry
                let direct = (epUrl.hasPrefix("http") && Self.isDirectPlayableMediaUrl(epUrl.lowercased())) ? epUrl : nil
                episodes.append(VideoEpisode(index: idx, name: parts.count > 1 ? parts[0] : "第\(idx + 1)集", url: epUrl, group: gName, directStreamUrl: direct))
                idx += 1
            }
        }
        return (item, episodes)
    }

    // MARK: - 增强版 XBPQ 规则引擎（修复 `$MOBILE_UA` / `;;!H` / 二次截取 / 线路标题 / 通用 HTML 兜底）

    private func loadXbpqRuleDict(for source: VideoSource) async -> [String: String]? {
        guard let ext = source.extSpec?.trimmingCharacters(in: .whitespacesAndNewlines), !ext.isEmpty else { return nil }
        var jsonRaw = ext
        if ext.hasPrefix("http://") || ext.hasPrefix("https://") {
            var fetched: String? = nil
            for cand in Self.expandCdnMirrors(ext) {
                if let u = URL(string: BookSourceEngine.normalizeUrl(cand)),
                   let (data, resp) = try? await session.data(from: u),
                   (resp as? HTTPURLResponse)?.statusCode == 200 {
                    fetched = String(decoding: data, as: UTF8.self); break
                }
            }
            guard let ok = fetched else { return nil }
            jsonRaw = ok
        }
        let clean = Self.sanitizeJsonControlCharsInStrings(jsonRaw)
        guard let d = clean.data(using: .utf8), let dict = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return nil }
        var out: [String: String] = [:]
        for (k, v) in dict { out[k] = "\(v)" }
        return out
    }

    private static func parseXbpqHeaders(_ raw: String?) -> [String: String] {
        var headers: [String: String] = ["User-Agent": BookSourceEngine.defaultUserAgent]
        guard let raw = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else { return headers }
        let mobileUA = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1"
        if !raw.contains("$") {
            if raw == "MOBILE_UA" { headers["User-Agent"] = mobileUA }
            else if raw == "PC_UA" { headers["User-Agent"] = BookSourceEngine.defaultUserAgent }
            else { headers["User-Agent"] = raw }
            return headers
        }
        for pair in raw.components(separatedBy: "#") {
            let kv = pair.components(separatedBy: "$")
            guard kv.count >= 2 else { continue }
            let k = kv[0].trimmingCharacters(in: .whitespaces)
            var v = kv[1].trimmingCharacters(in: .whitespaces)
            if v == "MOBILE_UA" { v = mobileUA }
            else if v == "PC_UA" { v = BookSourceEngine.defaultUserAgent }
            if !k.isEmpty && !v.isEmpty { headers[k] = v }
        }
        return headers
    }

    private static func cleanXbpqUrlTemplate(_ raw: String) -> String {
        if let semi = raw.range(of: ";;") {
            return String(raw[..<semi.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return raw.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func fetchXbpqFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        guard let rule = await loadXbpqRuleDict(for: source) else { return ([], [], false) }
        let cats: [VideoCategory] = (rule["分类"] ?? "").components(separatedBy: "#").compactMap { seg in
            let parts = seg.components(separatedBy: "$")
            return parts.count >= 2 ? VideoCategory(id: parts[1].trimmingCharacters(in: .whitespaces), name: parts[0].trimmingCharacters(in: .whitespaces)) : nil
        }
        let targetUrl: String
        if let q = query, !q.isEmpty, let st = rule["搜索url"], !st.isEmpty {
            let eq = BookSourceEngine.percentEncode(q, charset: "UTF-8")
            targetUrl = Self.cleanXbpqUrlTemplate(st).replacingOccurrences(of: "{wd}", with: eq).replacingOccurrences(of: "{pg}", with: "\(page)")
        } else if let ct = rule["分类url"], !ct.isEmpty {
            let cid = categoryId.isEmpty ? (cats.first?.id ?? "1") : categoryId
            targetUrl = Self.cleanXbpqUrlTemplate(ct)
                .replacingOccurrences(of: "{cateId}", with: cid)
                .replacingOccurrences(of: "{catePg}", with: "\(page)")
                .replacingOccurrences(of: "{area}", with: "")
                .replacingOccurrences(of: "{by}", with: "")
                .replacingOccurrences(of: "{class}", with: "")
                .replacingOccurrences(of: "{lang}", with: "")
                .replacingOccurrences(of: "{letter}", with: "")
                .replacingOccurrences(of: "{year}", with: "")
        } else if let home = rule["主页url"], !home.isEmpty {
            targetUrl = Self.cleanXbpqUrlTemplate(home)
        } else {
            return (cats, [], false)
        }
        guard let fetched = await fetchHtmlWithCfFallback(urlStr: targetUrl) else { return (cats, [], false) }
        var html = fetched.html
        let baseUrl = fetched.finalUrl

        if let secCut = rule["二次截取"], !secCut.isEmpty {
            let cut = Self.extractBetweenFirst(html, spec: secCut)
            if !cut.isEmpty { html = cut }
        }

        // 如果未指定自定义数组规则（如双龙精简 `;;!H` 规则），自动走通用智能影视 HTML 卡片解析器
        if (rule["数组"] ?? "").isEmpty {
            let (autoCats, autoItems) = Self.parseGenericMacCmsHtmlList(html: html, baseUrl: baseUrl, source: source)
            return (cats.isEmpty ? autoCats : cats, autoItems, autoItems.count >= 12)
        }

        let blocks = Self.extractBetweenAll(html, spec: rule["数组"] ?? "<a&&</a>")
        var items: [VideoItem] = [], seen = Set<String>()
        for blk in blocks {
            let title = Self.extractBetweenFirst(blk, spec: rule["标题"] ?? "title=\"&&\"").replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines)
            let fullLink = BookSourceEngine.resolveUrl(base: baseUrl, relative: (rule["链接前缀"] ?? "") + Self.extractBetweenFirst(blk, spec: rule["链接"] ?? "href=\"&&\""))
            guard !title.isEmpty && !fullLink.isEmpty && seen.insert(fullLink).inserted else { continue }
            var pic = Self.extractBetweenFirst(blk, spec: rule["图片"] ?? "data-original=\"&&\"||data-src=\"&&\"||src=\"&&\"")
            if !pic.isEmpty { pic = BookSourceEngine.resolveUrl(base: baseUrl, relative: (rule["图片前缀"] ?? "") + pic) }
            let sub = Self.extractBetweenFirst(blk, spec: rule["副标题"] ?? "")
            items.append(VideoItem(
                id: "\(source.id):\(Self.stableHash(fullLink))",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "VD", seed: "\(source.id)|\(fullLink)"),
                link: fullLink,
                posterUrl: pic.hasPrefix("http") ? pic : nil,
                posterReferer: baseUrl,
                sourceId: source.id,
                sourceName: source.name,
                status: sub.isEmpty ? "正片" : sub
            ))
        }
        return (cats, items, !items.isEmpty)
    }

    private func fetchXbpqDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let rule = await loadXbpqRuleDict(for: source),
              let fetched = await fetchHtmlWithCfFallback(urlStr: item.link) else { return (item, []) }
        let html = fetched.html
        let baseUrl = fetched.finalUrl

        if (rule["播放数组"] ?? "").isEmpty {
            let autoEps = Self.parseGenericMacCmsHtmlDetailEpisodes(html: html, baseUrl: baseUrl, startIndex: 0)
            if !autoEps.isEmpty { return (item, autoEps) }
        }

        let lineNames: [String] = {
            if let lr = rule["线路数组"], !lr.isEmpty {
                return Self.extractBetweenAll(html, spec: lr).map { blk in
                    let t = Self.extractBetweenFirst(blk, spec: rule["线路标题"] ?? ">&&<")
                    return t.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines)
                }.filter { !$0.isEmpty }
            }
            return []
        }()

        let playBlocks = Self.extractBetweenAll(html, spec: rule["播放数组"] ?? "<ul&&</ul>")
        var episodes: [VideoEpisode] = [], idx = 0
        for (gIdx, blk) in playBlocks.enumerated() {
            let gName = gIdx < lineNames.count ? lineNames[gIdx] : "线路 \(gIdx + 1)"
            for tag in Self.extractBetweenAll(blk, spec: rule["播放列表"] ?? "<a&&/a>") {
                let fullUrl = BookSourceEngine.resolveUrl(base: baseUrl, relative: (rule["播放链接前缀"] ?? "") + Self.extractBetweenFirst(tag, spec: "href=\"&&\""))
                let title = Self.extractBetweenFirst(tag, spec: rule["播放标题"] ?? ">&&<").replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines)
                if !fullUrl.isEmpty {
                    episodes.append(VideoEpisode(index: idx, name: title.isEmpty ? "第\(idx + 1)集" : title, url: fullUrl, group: gName))
                    idx += 1
                }
            }
        }
        return (item, episodes)
    }

    // MARK: - 通用 TVBox Player JSON 解析（支持多画质数组 + 外挂字幕 + Header）

    private static func parseTvBoxPlayerJson(_ rawJson: String, defaultHeaders: [String: String]) -> (streams: [PlayableStream], needsSniff: Bool)? {
        let trimmed = rawJson.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let d = trimmed.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return nil }
        let parseFlag = (root["parse"] as? Int) ?? Int("\(root["parse"] ?? "0")") ?? 0
        let jxFlag = (root["jx"] as? Int) ?? 0
        var h = defaultHeaders
        if let hMap = (root["header"] ?? root["headers"]) as? [String: Any] {
            for (k, v) in hMap { h[k] = "\(v)" }
        }
        var subs: [VideoSubtitleTrack] = []
        if let sStr = root["subt"] as? String, sStr.hasPrefix("http") {
            subs.append(VideoSubtitleTrack(file: sStr, label: "外挂字幕"))
        } else if let sArr = root["subs"] as? [[String: Any]] {
            for so in sArr {
                if let u = so["url"] as? String, u.hasPrefix("http") {
                    subs.append(VideoSubtitleTrack(file: u, label: (so["name"] as? String) ?? "字幕"))
                }
            }
        }

        var streams: [PlayableStream] = []
        if let uStr = root["url"] as? String, uStr.hasPrefix("http"), let u = URL(string: BookSourceEngine.normalizeUrl(uStr)) {
            streams.append(PlayableStream(url: u, headers: h, quality: "主线路", subtitles: subs))
        } else if let arr = root["url"] as? [String] {
            var i = 0
            while i < arr.count {
                let a = arr[i].trimmingCharacters(in: .whitespacesAndNewlines)
                let b = (i + 1 < arr.count) ? arr[i + 1].trimmingCharacters(in: .whitespacesAndNewlines) : nil
                if let b, b.hasPrefix("http"), let u = URL(string: BookSourceEngine.normalizeUrl(b)) {
                    streams.append(PlayableStream(url: u, headers: h, quality: a.isEmpty ? "线路" : a, subtitles: subs))
                    i += 2
                } else if a.hasPrefix("http"), let u = URL(string: BookSourceEngine.normalizeUrl(a)) {
                    streams.append(PlayableStream(url: u, headers: h, quality: "线路", subtitles: subs))
                    i += 1
                } else {
                    i += 1
                }
            }
        }
        return (streams, parseFlag == 1 || jxFlag == 1)
    }

    // MARK: - AES-128-CBC / 镜像 / 全格式伪装解包 / 逐 UnicodeScalar JSON 清洗

    static func aesCbcDecryptBase64(_ b64: String, key: String, iv: String) -> String? {
        guard let cipherData = Data(base64Encoded: b64, options: .ignoreUnknownCharacters),
              let keyBytes = key.data(using: .utf8),
              let ivBytes = iv.data(using: .utf8) else { return nil }
        let outCapacity = cipherData.count + kCCBlockSizeAES128
        var outBuffer = [UInt8](repeating: 0, count: outCapacity)
        var outLen: size_t = 0
        let status = cipherData.withUnsafeBytes { cPtr in
            keyBytes.withUnsafeBytes { kPtr in
                ivBytes.withUnsafeBytes { iPtr in
                    CCCrypt(
                        CCOperation(kCCDecrypt), CCAlgorithm(kCCAlgorithmAES), CCOptions(kCCOptionPKCS7Padding),
                        kPtr.baseAddress, kCCKeySizeAES128, iPtr.baseAddress,
                        cPtr.baseAddress, cipherData.count, &outBuffer, outCapacity, &outLen
                    )
                }
            }
        }
        guard status == kCCSuccess else { return nil }
        return String(decoding: outBuffer.prefix(outLen), as: UTF8.self)
    }

    static func aesCbcEncryptToBase64(_ plain: String, key: String, iv: String) -> String? {
        guard let plainData = plain.data(using: .utf8),
              let keyBytes = key.data(using: .utf8),
              let ivBytes = iv.data(using: .utf8) else { return nil }
        let outCapacity = plainData.count + kCCBlockSizeAES128
        var outBuffer = [UInt8](repeating: 0, count: outCapacity)
        var outLen: size_t = 0
        let status = plainData.withUnsafeBytes { pPtr in
            keyBytes.withUnsafeBytes { kPtr in
                ivBytes.withUnsafeBytes { iPtr in
                    CCCrypt(
                        CCOperation(kCCEncrypt), CCAlgorithm(kCCAlgorithmAES), CCOptions(kCCOptionPKCS7Padding),
                        kPtr.baseAddress, kCCKeySizeAES128, iPtr.baseAddress,
                        pPtr.baseAddress, plainData.count, &outBuffer, outCapacity, &outLen
                    )
                }
            }
        }
        guard status == kCCSuccess else { return nil }
        return Data(outBuffer.prefix(outLen)).base64EncodedString()
    }

    static func expandCdnMirrors(_ rawUrl: String) -> [String] {
        var list = [rawUrl]
        if rawUrl.contains("cdn.jsdmirror.com/gh/") {
            let tail = rawUrl.components(separatedBy: "cdn.jsdmirror.com/gh/").last ?? ""
            let parts = tail.components(separatedBy: "@")
            if parts.count == 2 {
                list.append("https://gh-proxy.com/https://raw.githubusercontent.com/\(parts[0])/\(parts[1])")
                list.append("https://fastly.jsdelivr.net/gh/\(tail)")
                list.append("https://raw.githubusercontent.com/\(parts[0])/\(parts[1])")
            }
        } else if rawUrl.hasPrefix("https://raw.githubusercontent.com/") {
            list.append("https://gh-proxy.com/\(rawUrl)")
            list.append("https://gh-proxy.org/\(rawUrl)")
        }
        return list
    }

    private static func extractBetweenAll(_ text: String, spec: String) -> [String] {
        let parts = spec.components(separatedBy: "&&")
        guard parts.count >= 2, !parts[0].isEmpty, !parts[1].isEmpty else { return [] }
        var results: [String] = []
        var searchStart = text.startIndex
        while let r1 = text.range(of: parts[0], range: searchStart..<text.endIndex),
              let r2 = text.range(of: parts[1], range: r1.upperBound..<text.endIndex) {
            results.append(String(text[r1.upperBound..<r2.lowerBound]))
            searchStart = r2.upperBound
            if results.count >= 250 { break }
        }
        return results
    }

    private static func extractBetweenFirst(_ text: String, spec: String) -> String {
        for alt in spec.components(separatedBy: "||") {
            if let first = extractBetweenAll(text, spec: alt).first, !first.isEmpty { return first }
        }
        return ""
    }

    static func stringifyExt(_ rawExt: Any?, baseUrl: String) -> String? {
        if let str = rawExt as? String {
            let t = str.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !t.isEmpty else { return nil }
            if t.hasPrefix("./") || t.hasPrefix("../") || (t.hasSuffix(".json") && !t.hasPrefix("{")) {
                return BookSourceEngine.resolveUrl(base: baseUrl, relative: t)
            }
            return t
        }
        if let obj = rawExt, JSONSerialization.isValidJSONObject(obj),
           let data = try? JSONSerialization.data(withJSONObject: obj) {
            return String(decoding: data, as: UTF8.self)
        }
        return nil
    }

    static func stableHash(_ s: String) -> String {
        var h: UInt64 = 5381
        for b in s.utf8 { h = ((h << 5) &+ h) &+ UInt64(b) }
        return String(h, radix: 16)
    }

    static func buildMirrorCandidates(_ rawUrl: String) -> [String] {
        let clean = BookSourceEngine.normalizeUrl(rawUrl)
        var out = [clean]
        if let qIdx = clean.firstIndex(of: "?") {
            let base = String(clean[..<qIdx])
            let query = String(clean[qIdx...])
            if base.lowercased().hasSuffix("/m/") {
                out.append("\(base)111.php\(query)")
                out.append("\(base)index.json\(query)")
            } else if base.lowercased().hasSuffix("/m") {
                out.append("\(base)/111.php\(query)")
                out.append("\(base)/index.json\(query)")
            }
        } else if clean.lowercased().contains("nxog.top") && !clean.lowercased().contains(".php") {
            let trimmed = clean.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            out.append("\(trimmed)/111.php")
        }
        if clean.hasPrefix("https://raw.githubusercontent.com/") {
            out.append("https://gh-proxy.com/\(clean)")
            out.append("https://gh-proxy.org/\(clean)")
        }
        return out
    }

    /// 支持 PNG / JPG / GIF / WebP 任意偏移伪装图提取 `**` 后 Base64 密文
    static func extractTextFromRawBytes(_ data: Data) -> String {
        let bytes = [UInt8](data)
        let isImg = (bytes.count >= 4 && bytes[0] == 0x89 && bytes[1] == 0x50) // PNG
            || (bytes.count >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8) // JPG
            || (bytes.count >= 4 && bytes[0] == 0x47 && bytes[1] == 0x49 && bytes[2] == 0x46) // GIF
            || (bytes.count >= 12 && bytes[0] == 0x52 && bytes[1] == 0x49 && bytes[8] == 0x57 && bytes[9] == 0x45) // WebP
        if isImg {
            let limit = min(bytes.count - 2, 512 * 1024)
            for i in 0..<max(0, limit) {
                if bytes[i] == 0x2A && bytes[i + 1] == 0x2A {
                    let tail = String(decoding: bytes[i...], as: UTF8.self)
                    let unwrapped = unwrapTvBoxPayload(tail)
                    if unwrapped.hasPrefix("{") || unwrapped.hasPrefix("[") { return unwrapped }
                }
            }
        }
        return String(decoding: data, as: UTF8.self)
    }

    static func unwrapTvBoxPayload(_ raw: String) -> String {
        var working = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if working.hasPrefix("{") || working.hasPrefix("[") { return working }
        if let range = working.range(of: "**") {
            let b64 = String(working[range.upperBound...]).trimmingCharacters(in: .whitespacesAndNewlines)
            if let decodedData = Data(base64Encoded: b64, options: .ignoreUnknownCharacters) {
                let decoded = String(decoding: decodedData, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
                if decoded.hasPrefix("{") || decoded.hasPrefix("[") { return decoded }
                working = decoded
            }
        }
        if let idx = working.range(of: "2423"),
           let plain = decryptTvBoxCbcHex(String(working[idx.lowerBound...])) {
            return plain
        }
        if working.hasPrefix("eyJ"), working.count >= 24,
           let decodedData = Data(base64Encoded: working, options: .ignoreUnknownCharacters) {
            let decoded = String(decoding: decodedData, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
            if decoded.hasPrefix("{") || decoded.hasPrefix("[") { return decoded }
        }
        return working
    }

    static func decryptTvBoxCbcHex(_ hexRaw: String) -> String? {
        let hex = hexRaw.replacingOccurrences(of: "\\s+", with: "", options: .regularExpression).lowercased()
        guard hex.hasPrefix("2423"), let sepRange = hex.range(of: "2324"), hex.count > 40 else { return nil }
        let keyHexStart = hex.index(hex.startIndex, offsetBy: 4)
        let cipherEnd = hex.index(hex.endIndex, offsetBy: -26)
        guard keyHexStart < sepRange.lowerBound, sepRange.upperBound < cipherEnd,
              let keyData = hexToData(String(hex[keyHexStart..<sepRange.lowerBound])),
              let ivData = hexToData(String(hex[cipherEnd...])),
              let cipherData = hexToData(String(hex[sepRange.upperBound..<cipherEnd])) else { return nil }
        let keyRaw = String(decoding: keyData, as: UTF8.self).lowercased()
        let ivRaw = String(decoding: ivData, as: UTF8.self).lowercased()
        let key16 = keyRaw.count >= 16 ? String(keyRaw.prefix(16)) : keyRaw + String(repeating: "0", count: 16 - keyRaw.count)
        let iv16 = ivRaw.count >= 16 ? String(ivRaw.prefix(16)) : ivRaw + String(repeating: "0", count: 16 - ivRaw.count)
        return aesCbcDecryptBase64(cipherData.base64EncodedString(), key: key16, iv: iv16)?.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func hexToData(_ hex: String) -> Data? {
        guard hex.count % 2 == 0 else { return nil }
        var data = Data(capacity: hex.count / 2)
        var idx = hex.startIndex
        while idx < hex.endIndex {
            let next = hex.index(idx, offsetBy: 2)
            guard let byte = UInt8(hex[idx..<next], radix: 16) else { return nil }
            data.append(byte)
            idx = next
        }
        return data
    }

    static func sanitizeJsonControlCharsInStrings(_ raw: String) -> String {
        let scalars = Array(raw.unicodeScalars)
        var out = String.UnicodeScalarView()
        out.reserveCapacity(scalars.count)
        var inStr = false
        var esc = false
        var i = 0
        while i < scalars.count {
            let sc = scalars[i]
            let v = sc.value
            if inStr {
                if esc { out.append(sc); esc = false }
                else if v == 0x5C { out.append(sc); esc = true }
                else if v == 0x22 { out.append(sc); inStr = false }
                else if v == 0x0A { out.append("\\"); out.append("n") }
                else if v == 0x0D { }
                else if v == 0x09 { out.append("\\"); out.append("t") }
                else if v < 0x20 { }
                else { out.append(sc) }
                i += 1
            } else {
                if v == 0x22 { inStr = true; out.append(sc); i += 1 }
                else if v == 0x2F && i + 1 < scalars.count && scalars[i + 1].value == 0x2F {
                    i += 2
                    while i < scalars.count && scalars[i].value != 0x0A { i += 1 }
                } else if v == 0x2F && i + 1 < scalars.count && scalars[i + 1].value == 0x2A {
                    i += 2
                    while i + 1 < scalars.count && !(scalars[i].value == 0x2A && scalars[i + 1].value == 0x2F) { i += 1 }
                    i = min(scalars.count, i + 2)
                } else {
                    out.append(sc)
                    i += 1
                }
            }
        }
        let s = String(out)
        return s.replacingOccurrences(of: ",\\s*([\\]\\}])", with: "$1", options: .regularExpression)
    }

    static func parsePlayEpisodes(playFrom: String, playUrl: String) -> [VideoEpisode] {
        let groups = playFrom.components(separatedBy: "$$$")
        let blocks = playUrl.components(separatedBy: "$$$")
        var out: [VideoEpisode] = [], idx = 0
        for (gIdx, block) in blocks.enumerated() {
            let group = gIdx < groups.count && !groups[gIdx].isEmpty ? groups[gIdx] : "线路 \(gIdx + 1)"
            for entry in block.components(separatedBy: "#") {
                let t = entry.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !t.isEmpty else { continue }
                let parts = t.components(separatedBy: "$")
                let name = parts.count > 1 ? parts[0].trimmingCharacters(in: .whitespaces) : "第 \(idx + 1) 集"
                let url = parts.count > 1 ? parts[1].trimmingCharacters(in: .whitespaces) : t
                let direct = (url.hasPrefix("http") && Self.isDirectPlayableMediaUrl(url.lowercased())) ? url : nil
                out.append(VideoEpisode(index: idx, name: name, url: url, group: group, directStreamUrl: direct))
                idx += 1
            }
        }
        return out
    }
}
