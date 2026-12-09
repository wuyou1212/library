import CommonCrypto
import CryptoKit
import Foundation
import SwiftSoup

/// 图书馆 iOS 满血影视解析引擎（v2.0.0）：
/// - 原生支持正经电影/剧集/动漫/综艺秒播协议：
///   1. `csp_Jpys` / `csp_JpysGuard`（金牌/文采秒播，原生 MD5+SHA1 签名直出高清 `.m3u8`）；
///   2. `csp_AppGet` / `csp_AppQi`（王子/茉莉/蓝鹰/蓝鸟等蓝光 APP 接口，原生 AES-128-CBC 加密/解密直出 `.m3u8`）；
///   3. `csp_Dm84Guard`（巴士动漫，全站日漫/国漫/剧场版 HTML 抓取 + 流嗅探）；
///   4. 苹果 CMS JSON / XML、TVBox T4、`csp_AppYsV2`、`csp_XBPQ / XYQHiker`；
///   5. `csp_Bili` / `csp_BiliGuard`（B站原生公开直链点播）、`csp_Douban / csp_DouDouGuard`（豆瓣热播榜）；
///   6. `csp_MyDriveGuard` / `csp_Config`（我的云盘配置中心：夸克/UC/阿里网页登录管理）；
///   7. M3U（含 `ua` / `group-title` / `tvg-logo`）/`#genre#`/JSON 直播单。
/// - 彻底修复 Swift `Character("\r\n")` 合并字素导致双龙 JSON 清洗漏掉 CRLF 换行的致命 Bug（改用 `unicodeScalars` 逐标量清理）。
final class VideoSourceEngine {
    private let tlsDelegate = LenientTLSDelegate()
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 14
        cfg.timeoutIntervalForResource = 24
        cfg.httpCookieStorage = HTTPCookieStorage.shared
        return URLSession(configuration: cfg, delegate: tlsDelegate, delegateQueue: nil)
    }()

    struct ImportSummary {
        var sources: [VideoSource]
        var skippedAndroidJarCount: Int
    }

    private var liveCache: [String: (categories: [VideoCategory], items: [VideoItem])] = [:]
    private var appGetResolvedHostCache: [String: String] = [:]

    // MARK: - 一键导入片源（含 TVBox 多仓展开 + 双龙 /m/111.php 回退）

    func importFromUrl(_ rawUrl: String, depth: Int = 0) async throws -> ImportSummary {
        guard depth <= 2 else {
            return ImportSummary(sources: [], skippedAndroidJarCount: 0)
        }
        let candidates = Self.buildMirrorCandidates(rawUrl)
        var lastError: Error?

        for cand in candidates {
            guard let url = URL(string: cand) else { continue }
            for ua in ["okhttp/5.3.2", "okhttp/3.15", BookSourceEngine.defaultUserAgent] {
                var req = URLRequest(url: url)
                req.timeoutInterval = 14
                req.setValue(ua, forHTTPHeaderField: "User-Agent")
                do {
                    let (data, resp) = try await session.data(for: req)
                    if let http = resp as? HTTPURLResponse, !(200..<300).contains(http.statusCode) { continue }
                    let rawText = Self.extractTextFromRawBytes(data)

                    let subRepoUrls = Self.extractSubRepoUrls(raw: rawText, baseUrl: cand)
                    if !subRepoUrls.isEmpty && depth < 2 {
                        var mergedSources: [VideoSource] = []
                        var totalSkipped = 0
                        var seenIds = Set<String>()
                        for subUrl in subRepoUrls.prefix(5) {
                            if let subRes = try? await importFromUrl(subUrl, depth: depth + 1) {
                                for s in subRes.sources where seenIds.insert(s.id).inserted {
                                    mergedSources.append(s)
                                }
                                totalSkipped += subRes.skippedAndroidJarCount
                            }
                        }
                        if !mergedSources.isEmpty || totalSkipped > 0 {
                            return ImportSummary(sources: mergedSources, skippedAndroidJarCount: totalSkipped)
                        }
                    }

                    let parsed = Self.parseAnyVideoConfig(raw: rawText, sourceUrl: cand)
                    if !parsed.sources.isEmpty || parsed.skippedAndroidJarCount > 0 {
                        return parsed
                    }
                } catch {
                    lastError = error
                }
            }
        }
        if let err = lastError { throw err }
        throw NSError(domain: "VideoSourceEngine", code: -1, userInfo: [NSLocalizedDescriptionKey: "未解析出可用的影视站点或直播源"])
    }

    static func extractSubRepoUrls(raw: String, baseUrl: String) -> [String] {
        let unwrapped = unwrapTvBoxPayload(raw.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "\u{FEFF}", with: ""))
        let cleaned = sanitizeJsonControlCharsInStrings(unwrapped)
        guard let data = cleaned.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return []
        }
        if root["sites"] != nil || root["lives"] != nil { return [] }

        var urls: [String] = []
        if let storeHouse = root["storeHouse"] as? [[String: Any]] {
            for item in storeHouse {
                if let u = (item["sourceUrl"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !u.isEmpty {
                    urls.append(BookSourceEngine.resolveUrl(base: baseUrl, relative: u))
                }
            }
        }
        if let urlList = root["urls"] as? [[String: Any]] {
            for item in urlList {
                if let u = (item["url"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !u.isEmpty {
                    urls.append(BookSourceEngine.resolveUrl(base: baseUrl, relative: u))
                }
            }
        }
        return urls
    }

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
            return ImportSummary(sources: [src], skippedAndroidJarCount: 0)
        }

        // 2. 苹果 CMS XML 单站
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
            return ImportSummary(sources: [src], skippedAndroidJarCount: 0)
        }

        let unwrapped = unwrapTvBoxPayload(trimmed)
        let cleaned = sanitizeJsonControlCharsInStrings(unwrapped)
        guard let data = cleaned.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return ImportSummary(sources: [], skippedAndroidJarCount: 0)
        }

        // 3. 苹果 CMS JSON 单接口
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
            return ImportSummary(sources: [src], skippedAndroidJarCount: 0)
        }

        // 4. TVBox 配置全能原生提取
        var out: [VideoSource] = []
        var skippedJar = 0
        var addedDouban = false
        var addedCloudConfig = false

        if let sites = root["sites"] as? [[String: Any]] {
            for s in sites {
                let key = (s["key"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let name = (s["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? key
                let type = s["type"] as? Int ?? 3
                let api = (s["api"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let extRaw = Self.stringifyExt(s["ext"], baseUrl: sourceUrl)
                guard !name.isEmpty else { continue }
                let lowApi = api.lowercased()

                if type == 0 && api.hasPrefix("http") {
                    out.append(VideoSource(
                        id: "xml:\(Self.stableHash("\(key)|\(api)"))",
                        name: name,
                        kind: .maccmsXml,
                        baseUrl: api,
                        apiUrl: api,
                        repoUrl: sourceUrl,
                        extSpec: extRaw,
                        notes: "苹果 CMS XML"
                    ))
                } else if type == 1 && api.hasPrefix("http") {
                    out.append(VideoSource(
                        id: "cms:\(Self.stableHash("\(key)|\(api)"))",
                        name: name,
                        kind: .maccmsJson,
                        baseUrl: api,
                        apiUrl: api,
                        repoUrl: sourceUrl,
                        extSpec: extRaw,
                        notes: "苹果 CMS JSON"
                    ))
                } else if type == 4 && api.hasPrefix("http") {
                    out.append(VideoSource(
                        id: "t4:\(Self.stableHash("\(key)|\(api)"))",
                        name: name,
                        kind: .tvboxT4,
                        baseUrl: api,
                        apiUrl: api,
                        repoUrl: sourceUrl,
                        extSpec: extRaw,
                        notes: "TVBox T4 远程站点"
                    ))
                } else if lowApi.contains("csp_jpys") {
                    // 金牌 / 文采影视（双龙与饭太硬共同的王牌电影/剧集/动漫高清秒播站！）
                    let hosts = (extRaw?.isEmpty == false && extRaw!.contains("http"))
                        ? extRaw!
                        : "https://m.sizhengxt.com,https://m.jiabaide.cn"
                    out.append(VideoSource(
                        id: "jpys:\(Self.stableHash("\(key)|\(name)"))",
                        name: name,
                        kind: .jpysApi,
                        baseUrl: "https://m.sizhengxt.com",
                        apiUrl: hosts,
                        repoUrl: sourceUrl,
                        extSpec: hosts,
                        notes: "电影 / 剧集 / 动漫 / 综艺 · 高清直链秒播"
                    ))
                } else if (lowApi.contains("csp_appget") || lowApi.contains("csp_appqi")),
                          let ext = extRaw, !ext.isEmpty {
                    // 王子 / 茉莉 / 蓝鹰 / 蓝鸟（原生 AES-128-CBC 蓝光电影剧集站！）
                    out.append(VideoSource(
                        id: "appget:\(Self.stableHash("\(key)|\(name)"))",
                        name: name,
                        kind: .appGetApi,
                        baseUrl: sourceUrl,
                        apiUrl: api,
                        repoUrl: sourceUrl,
                        extSpec: ext,
                        notes: "电影 / 剧集 / 动漫 / 短剧 · 多线蓝光秒播"
                    ))
                } else if lowApi.contains("csp_dm84") {
                    out.append(VideoSource(
                        id: "dm84:\(Self.stableHash("\(key)|\(name)"))",
                        name: name,
                        kind: .dm84Html,
                        baseUrl: "https://dm84.net",
                        apiUrl: "https://dm84.net",
                        repoUrl: sourceUrl,
                        notes: "新番 / 国漫 / 日漫 / 剧场版"
                    ))
                } else if lowApi.contains("csp_appysv2"), let extUrl = extRaw, extUrl.hasPrefix("http") {
                    out.append(VideoSource(
                        id: "appys:\(Self.stableHash("\(key)|\(extUrl)"))",
                        name: name,
                        kind: .appYsV2,
                        baseUrl: extUrl,
                        apiUrl: extUrl,
                        repoUrl: sourceUrl,
                        extSpec: extUrl,
                        notes: "AppYsV2 原生解析"
                    ))
                } else if (lowApi.contains("csp_xbpq") || lowApi.contains("csp_xyqhiker") || lowApi.contains("csp_xyqbiu")),
                          let ext = extRaw, !ext.isEmpty {
                    out.append(VideoSource(
                        id: "xbpq:\(Self.stableHash("\(key)|\(ext.prefix(80))"))",
                        name: name,
                        kind: .xbpqRule,
                        baseUrl: sourceUrl,
                        apiUrl: api,
                        repoUrl: sourceUrl,
                        extSpec: ext,
                        notes: "XBPQ 规则站"
                    ))
                } else if (lowApi.contains("csp_mydrive") || lowApi.contains("csp_config")) && !addedCloudConfig {
                    addedCloudConfig = true
                    out.append(VideoSource(
                        id: "cloudcfg:\(Self.stableHash(sourceUrl))",
                        name: "我的云盘｜网盘配置",
                        kind: .cloudDriveConfig,
                        baseUrl: "https://pan.quark.cn/",
                        apiUrl: api,
                        repoUrl: sourceUrl,
                        notes: "夸克 / UC / 阿里网盘网页登录与配置"
                    ))
                } else if lowApi.contains("csp_bili") {
                    out.append(VideoSource(
                        id: "bili:\(Self.stableHash("\(key)|\(name)"))",
                        name: name,
                        kind: .biliApi,
                        baseUrl: "https://www.bilibili.com/",
                        apiUrl: api,
                        repoUrl: sourceUrl,
                        extSpec: extRaw,
                        notes: "B站原生高清点播"
                    ))
                } else if (lowApi.contains("csp_douban") || lowApi.contains("csp_doudou")) && !addedDouban {
                    addedDouban = true
                    out.append(VideoSource(
                        id: "douban:\(Self.stableHash(sourceUrl))",
                        name: "豆瓣热播榜",
                        kind: .doubanHot,
                        baseUrl: "https://m.douban.com/",
                        apiUrl: "https://m.douban.com/rexxar/api/v2/subject_collection",
                        repoUrl: sourceUrl,
                        notes: "豆瓣电影 / 剧集 / 动漫 / 综艺热榜"
                    ))
                } else {
                    skippedJar += 1
                }
            }
        }

        // 5. 提取 TVBox 直播单（完整保留 `ua`）
        if let lives = root["lives"] as? [[String: Any]] {
            for (idx, live) in lives.enumerated() {
                let customUa = (live["ua"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
                if let u = (live["url"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !u.isEmpty {
                    let resolved = BookSourceEngine.resolveUrl(base: sourceUrl, relative: u)
                    if resolved.hasPrefix("http") {
                        let name = (live["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "直播频道 \(idx + 1)"
                        out.append(VideoSource(
                            id: "live:\(Self.stableHash("\(name)|\(resolved)"))",
                            name: name,
                            kind: .m3uPlaylist,
                            baseUrl: resolved,
                            apiUrl: resolved,
                            repoUrl: sourceUrl,
                            userAgent: customUa,
                            notes: "TVBox 直播单"
                        ))
                    }
                } else if let channels = live["channels"] as? [[String: Any]] {
                    for ch in channels {
                        let cname = (ch["name"] as? String) ?? "直播组 \(idx + 1)"
                        if let rawUrls = ch["urls"] as? [String], let first = rawUrls.first {
                            let clean = first.replacingOccurrences(of: "proxy://do=live&type=txt&ext=", with: "")
                            let decoded = Data(base64Encoded: clean).flatMap { String(data: $0, encoding: .utf8) } ?? first
                            let resolved = BookSourceEngine.resolveUrl(base: sourceUrl, relative: decoded)
                            if resolved.hasPrefix("http") {
                                out.append(VideoSource(
                                    id: "live:\(Self.stableHash("\(cname)|\(resolved)"))",
                                    name: cname,
                                    kind: .m3uPlaylist,
                                    baseUrl: resolved,
                                    apiUrl: resolved,
                                    repoUrl: sourceUrl,
                                    userAgent: customUa,
                                    notes: "TVBox 直播单"
                                ))
                            }
                        }
                    }
                }
            }
        }
        return ImportSummary(sources: out, skippedAndroidJarCount: skippedJar)
    }

    // MARK: - 拉取片库 / 直播列表与搜索

    func fetchFeed(
        source: VideoSource,
        categoryId: String = "",
        page: Int = 1,
        query: String? = nil
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        switch source.kind {
        case .jpysApi:
            return try await fetchJpysFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .appGetApi:
            return try await fetchAppGetFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .dm84Html:
            return try await fetchDm84Feed(source: source, categoryId: categoryId, page: page, query: query)
        case .m3uPlaylist:
            return try await fetchLiveFeed(source: source, categoryId: categoryId, query: query)
        case .biliApi:
            return try await fetchBiliFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .doubanHot:
            return try await fetchDoubanFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .cloudDriveConfig:
            return ([VideoCategory(id: "cloud", name: "云盘配置")], [], false)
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
        switch source.kind {
        case .jpysApi:
            return try await fetchJpysDetail(item: item, source: source)
        case .appGetApi:
            return try await fetchAppGetDetail(item: item, source: source)
        case .dm84Html:
            return try await fetchDm84Detail(item: item, source: source)
        case .m3uPlaylist:
            let ep = VideoEpisode(index: 0, name: item.title, url: item.link, group: item.status, directStreamUrl: item.link)
            return (item, [ep])
        case .biliApi:
            return try await fetchBiliDetail(item: item)
        case .doubanHot, .cloudDriveConfig:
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

    // MARK: - 解析最终可播放流

    func resolvePlayableStream(episode: VideoEpisode, source: VideoSource) async throws -> PlayableStream? {
        var defaultHeaders: [String: String] = [
            "User-Agent": (source.userAgent?.isEmpty == false) ? source.userAgent! : BookSourceEngine.defaultUserAgent
        ]
        if let ref = BookSourceEngine.sanitizeHeaderValue(source.baseUrl) {
            defaultHeaders["Referer"] = ref
        }

        if source.kind == .jpysApi {
            return try await resolveJpysStream(episode: episode, source: source)
        }
        if source.kind == .appGetApi {
            return try await resolveAppGetStream(episode: episode, source: source)
        }
        if source.kind == .biliApi {
            return try await resolveBiliStream(episode: episode)
        }

        if let direct = episode.directStreamUrl, let u = URL(string: BookSourceEngine.normalizeUrl(direct)) {
            return PlayableStream(url: u, headers: defaultHeaders)
        }

        if source.kind == .tvboxT4 {
            let base = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            let sep = base.contains("?") ? "&" : "?"
            let eqUrl = episode.url.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? episode.url
            let eqFlag = episode.group.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? episode.group
            if let reqUrl = URL(string: "\(base)\(sep)play=\(eqUrl)&flag=\(eqFlag)") {
                let (data, _) = try await session.data(from: reqUrl)
                if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                   let u = obj["url"] as? String, u.hasPrefix("http"),
                   let parsedUrl = URL(string: BookSourceEngine.normalizeUrl(u)) {
                    var h = defaultHeaders
                    if let headerMap = obj["header"] as? [String: Any] {
                        for (k, v) in headerMap { h[k] = "\(v)" }
                    }
                    return PlayableStream(url: parsedUrl, headers: h)
                }
            }
        }

        let rawUrl = episode.url.trimmingCharacters(in: .whitespacesAndNewlines)
        let lower = rawUrl.lowercased()
        if lower.hasPrefix("http") && (lower.contains(".m3u8") || lower.contains(".mp4") || lower.contains(".flv") || lower.contains(".mkv") || lower.contains("m3u8?")) {
            if let u = URL(string: BookSourceEngine.normalizeUrl(rawUrl)) {
                return PlayableStream(url: u, headers: defaultHeaders)
            }
        }

        if lower.hasPrefix("http") {
            if let sniffed = await HeadlessWebFetcher.shared.sniffVideoStream(pageUrl: rawUrl, headers: defaultHeaders, timeoutSeconds: 12.0),
               let u = URL(string: BookSourceEngine.normalizeUrl(sniffed.streamUrl)) {
                return PlayableStream(url: u, headers: sniffed.headers)
            }
            if let fallbackUrl = URL(string: BookSourceEngine.normalizeUrl(rawUrl)) {
                return PlayableStream(url: fallbackUrl, headers: defaultHeaders)
            }
        }
        return nil
    }

    // MARK: - ★ 引擎 1：金牌 / 文采影视 (`csp_Jpys` / `csp_JpysGuard`) 原生秒播客户端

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
        let signSource = query.isEmpty
            ? "key=\(Self.jpysSignKey)&t=\(ts)"
            : "\(query)&key=\(Self.jpysSignKey)&t=\(ts)"
        let md5Hex = Insecure.MD5.hash(data: Data(signSource.utf8)).map { String(format: "%02x", $0) }.joined()
        let sha1Hex = Insecure.SHA1.hash(data: Data(md5Hex.utf8)).map { String(format: "%02x", $0) }.joined()

        let fullStr = query.isEmpty ? "\(host)\(path)" : "\(host)\(path)?\(query)"
        guard let url = URL(string: BookSourceEngine.normalizeUrl(fullStr)) else { return [:] }
        var req = URLRequest(url: url)
        req.timeoutInterval = 12
        req.setValue("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36", forHTTPHeaderField: "User-Agent")
        req.setValue("\(host)/", forHTTPHeaderField: "Referer")
        req.setValue(ts, forHTTPHeaderField: "t")
        req.setValue(sha1Hex, forHTTPHeaderField: "sign")
        req.setValue("58a80c52-138c-48fd-8edb-138fd74d12c8", forHTTPHeaderField: "deviceid")
        let (data, _) = try await session.data(for: req)
        return (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
    }

    private func fetchJpysFeed(
        source: VideoSource,
        categoryId: String,
        page: Int,
        query: String?
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let cats = [
            VideoCategory(id: "1", name: "电影"),
            VideoCategory(id: "2", name: "电视剧"),
            VideoCategory(id: "3", name: "综艺"),
            VideoCategory(id: "4", name: "动漫")
        ]
        let hosts = jpysHosts(for: source)
        for host in hosts {
            let path: String
            let qStr: String
            if let kw = query?.trimmingCharacters(in: .whitespacesAndNewlines), !kw.isEmpty {
                let encoded = kw.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? kw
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
                let remarks = (o["vodRemarks"] as? String) ?? ""
                let year = "\(o["vodYear"] ?? "")"
                return VideoItem(
                    id: "\(source.id):\(vid)",
                    title: title,
                    catalogCode: BookSourceEngine.catalogCode(prefix: "JP", seed: vid),
                    link: "\(host)|\(vid)",
                    posterUrl: (pic?.hasPrefix("http") == true) ? pic : nil,
                    sourceId: source.id,
                    sourceName: source.name,
                    year: String(year.prefix(4)),
                    status: remarks.isEmpty ? "高清" : remarks,
                    director: (o["vodDirector"] as? String) ?? "",
                    description: (o["vodContent"] as? String)?.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression) ?? ""
                )
            }
            if !items.isEmpty {
                return (cats, items, items.count >= 18)
            }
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

    private func resolveJpysStream(episode: VideoEpisode, source: VideoSource) async throws -> PlayableStream? {
        let parts = episode.url.components(separatedBy: "|")
        guard parts.count >= 3 else { return nil }
        let host = parts[0], vid = parts[1], nid = parts[2]
        let root = try await jpysSignedRequest(
            host: host,
            path: "/api/mw-movie/anonymous/v2/video/episode/url",
            query: "clientType=1&id=\(vid)&nid=\(nid)"
        )
        guard let d = root["data"] as? [String: Any],
              let list = d["list"] as? [[String: Any]],
              let streamStr = list.first?["url"] as? String,
              let url = URL(string: BookSourceEngine.normalizeUrl(streamStr)) else { return nil }
        return PlayableStream(url: url, headers: [
            "User-Agent": BookSourceEngine.defaultUserAgent,
            "Referer": "\(host)/"
        ])
    }

    // MARK: - ★ 引擎 2：AppGet / AppQi (`csp_AppGet` / `csp_AppQi` AES-128-CBC 蓝光客户端)

    private struct AppGetConfig {
        let host: String
        let key: String
        let iv: String
        let apiPrefix: String // "getappapi.index" 或 "qijiappapi.index"
        let initAction: String // "initV119" 或 "initV122"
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
                let firstLine = String(decoding: txtData, as: UTF8.self)
                    .components(separatedBy: .newlines)
                    .map { $0.trimmingCharacters(in: CharacterSet(charactersIn: " /\r\n")) }
                    .first { $0.hasPrefix("http") } ?? ""
                host = firstLine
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
            let ek = k.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? k
            let ev = v.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? v
            return "\(ek)=\(ev)"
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

    private func fetchAppGetFeed(
        source: VideoSource,
        categoryId: String,
        page: Int,
        query: String?
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        guard let cfg = await resolveAppGetConfig(for: source) else { return ([], [], false) }
        var cats: [VideoCategory] = []

        if page == 1 && (query ?? "").isEmpty {
            if let initObj = try? await appGetPost(cfg, action: cfg.initAction, form: [:]) {
                let typeList = (initObj["type_list"] as? [[String: Any]]) ?? []
                cats = typeList.compactMap { t in
                    let id = "\(t["type_id"] ?? "")"
                    let name = "\(t["type_name"] ?? "")"
                    if id.isEmpty || name.isEmpty || name == "全部" { return nil }
                    return VideoCategory(id: id, name: name)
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

        let items: [VideoItem] = rawList.compactMap { o in
            let vid = "\(o["vod_id"] ?? "")"
            let title = (o["vod_name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !vid.isEmpty && !title.isEmpty else { return nil }
            let pic = o["vod_pic"] as? String
            return VideoItem(
                id: "\(source.id):\(vid)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "AG", seed: "\(source.id)|\(vid)"),
                link: vid,
                posterUrl: (pic?.hasPrefix("http") == true) ? pic : nil,
                sourceId: source.id,
                sourceName: source.name,
                year: String("\(o["vod_year"] ?? "")".prefix(4)),
                status: (o["vod_remarks"] as? String) ?? "蓝光",
                description: (o["vod_blurb"] as? String) ?? ""
            )
        }
        return (cats, items, items.count >= 15)
    }

    private func fetchAppGetDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let cfg = await resolveAppGetConfig(for: source) else { return (item, []) }
        let d = try await appGetPost(cfg, action: "vodDetail", form: ["vod_id": item.link])
        let playList = (d["vod_play_list"] as? [[String: Any]]) ?? []
        var eps: [VideoEpisode] = []
        var idx = 0
        for line in playList {
            let pInfo = (line["player_info"] as? [String: Any]) ?? [:]
            let gName = ((pInfo["show"] as? String) ?? (pInfo["from"] as? String) ?? "蓝光线路").trimmingCharacters(in: .whitespacesAndNewlines)
            let parseApi = (pInfo["parse"] as? String) ?? ""
            let urls = (line["urls"] as? [[String: Any]]) ?? []
            for uObj in urls {
                let name = (uObj["name"] as? String) ?? "第\(idx + 1)集"
                let rawU = (uObj["url"] as? String) ?? ""
                let token = (uObj["token"] as? String) ?? ""
                let direct = (rawU.hasPrefix("http") && (rawU.contains(".m3u8") || rawU.contains(".mp4"))) ? rawU : nil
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
            return PlayableStream(url: u, headers: ["User-Agent": BookSourceEngine.defaultUserAgent])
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
            return PlayableStream(url: u, headers: ["User-Agent": BookSourceEngine.defaultUserAgent])
        }
        if let uStr = res["url"] as? String, uStr.hasPrefix("http"), let u = URL(string: BookSourceEngine.normalizeUrl(uStr)) {
            return PlayableStream(url: u, headers: ["User-Agent": BookSourceEngine.defaultUserAgent])
        }
        return nil
    }

    // MARK: - ★ 引擎 3：巴士动漫 (`csp_Dm84Guard`, `https://dm84.net/`) 原生客户端

    private func fetchDm84Feed(
        source: VideoSource,
        categoryId: String,
        page: Int,
        query: String?
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let cats = [
            VideoCategory(id: "1", name: "国产动漫"),
            VideoCategory(id: "2", name: "日本动漫"),
            VideoCategory(id: "3", name: "欧美动漫"),
            VideoCategory(id: "4", name: "动漫电影")
        ]
        let base = "https://dm84.net"
        let targetStr: String
        if let q = query?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty {
            let eq = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q
            targetStr = "\(base)/s----------\(page)---.html?wd=\(eq)"
        } else {
            let cid = categoryId.isEmpty ? "2" : categoryId
            targetStr = "\(base)/list-\(cid)-\(page).html"
        }
        guard let url = URL(string: targetStr) else { return (cats, [], false) }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        let (data, _) = try await session.data(for: req)
        let html = String(decoding: data, as: UTF8.self)
        guard let doc = try? SwiftSoup.parse(html, base) else { return (cats, [], false) }
        let cards = ((try? doc.select("ul.v_list li, .item").array()) ?? [])
        var items: [VideoItem] = []
        var seen = Set<String>()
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
                sourceId: source.id,
                sourceName: source.name,
                status: sub
            ))
        }
        return (cats, items, items.count >= 12)
    }

    private func fetchDm84Detail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let url = URL(string: BookSourceEngine.normalizeUrl(item.link)) else { return (item, []) }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        let (data, _) = try await session.data(for: req)
        let html = String(decoding: data, as: UTF8.self)
        guard let doc = try? SwiftSoup.parse(html, item.link) else { return (item, []) }
        let lists = ((try? doc.select("ul.play_list").array()) ?? [])
        var eps: [VideoEpisode] = []
        var idx = 0
        for (lIdx, ul) in lists.enumerated() {
            let links = (try? ul.select("a").array()) ?? []
            for a in links {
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
        if let intro = try? doc.select(".p_txt, .intro").first()?.text(), !intro.isEmpty {
            updated.description = intro
        }
        return (updated, eps)
    }

    // MARK: - 直播源引擎（自定义 UA + M3U `group-title`/`tvg-logo` + `#genre#` + JSON）

    private func fetchLiveFeed(
        source: VideoSource,
        categoryId: String,
        query: String?
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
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
            var groupOrder: [String] = []
            var seenG = Set<String>()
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
        } else if items.count > 180 {
            items = Array(items.prefix(180))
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
            if let arr = json as? [[String: Any]] {
                groups = arr
            } else if let dict = json as? [String: Any], let arr = (dict["lives"] ?? dict["data"] ?? dict["channels"]) as? [[String: Any]] {
                groups = arr
            } else {
                groups = []
            }
            for g in groups {
                let gName = (g["group"] as? String) ?? (g["name"] as? String) ?? "直播频道"
                if let channels = g["channels"] as? [[String: Any]] {
                    for ch in channels {
                        let title = (ch["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                        let urls = (ch["urls"] as? [String]) ?? ((ch["url"] as? String).map { [$0] } ?? [])
                        guard !title.isEmpty, let first = urls.first(where: { $0.hasPrefix("http") }) else { continue }
                        out.append(VideoItem(
                            id: "\(source.id):\(Self.stableHash("\(title)|\(first)"))",
                            title: title,
                            catalogCode: BookSourceEngine.catalogCode(prefix: "LV", seed: "\(title)|\(first)"),
                            link: first,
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
                let url = String(line[line.index(after: comma)...]).trimmingCharacters(in: .whitespaces)
                if url.hasPrefix("http") {
                    out.append(VideoItem(
                        id: "\(source.id):\(Self.stableHash("\(title)|\(url)"))",
                        title: title,
                        catalogCode: BookSourceEngine.catalogCode(prefix: "LV", seed: "\(title)|\(url)"),
                        link: url,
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

    private func fetchBiliFeed(
        source: VideoSource,
        categoryId: String,
        page: Int,
        query: String?
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let cats = (query == nil || query?.isEmpty == true) ? await loadBiliCategories(for: source) : []
        let kw: String
        if let q = query?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty { kw = q }
        else if !categoryId.isEmpty { kw = categoryId }
        else { kw = cats.first?.id ?? "纪录片超清" }

        let eq = kw.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? kw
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

    private func resolveBiliStream(episode: VideoEpisode) async throws -> PlayableStream? {
        let parts = episode.url.components(separatedBy: "|")
        guard parts.count >= 2 else { return nil }
        guard let url = URL(string: "https://api.bilibili.com/x/player/playurl?bvid=\(parts[0])&cid=\(parts[1])&qn=64&fnval=1&platform=html5&high_quality=1") else { return nil }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.bilibili.com/", forHTTPHeaderField: "Referer")
        req.setValue("buvid3=infoc;", forHTTPHeaderField: "Cookie")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any],
              let durls = d["durl"] as? [[String: Any]],
              let streamStr = durls.first?["url"] as? String,
              let streamUrl = URL(string: streamStr) else { return nil }
        return PlayableStream(url: streamUrl, headers: ["User-Agent": BookSourceEngine.defaultUserAgent, "Referer": "https://www.bilibili.com/"])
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
                sourceId: source.id,
                sourceName: source.name,
                year: (o["year"] as? String) ?? "",
                status: rating > 0 ? String(format: "豆瓣 %.1f", rating) : "热播",
                description: (o["card_subtitle"] as? String) ?? ""
            )
        }
        return (cats, items, items.count >= 18)
    }

    // MARK: - 苹果 CMS JSON/XML / T4 / AppYsV2 / XBPQ

    private func fetchMacCmsOrT4Feed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let base = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let sep = base.contains("?") ? "&" : "?"
        let reqUrlStr: String
        if source.kind == .tvboxT4 {
            if let q = query, !q.isEmpty {
                let eq = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q
                reqUrlStr = "\(base)\(sep)wd=\(eq)&pg=\(page)"
            } else if !categoryId.isEmpty { reqUrlStr = "\(base)\(sep)ac=list&t=\(categoryId)&pg=\(page)" }
            else { reqUrlStr = "\(base)\(sep)ac=list&pg=\(page)" }
        } else {
            if let q = query, !q.isEmpty {
                let eq = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q
                reqUrlStr = "\(base)\(sep)ac=videolist&wd=\(eq)&pg=\(page)"
            } else if !categoryId.isEmpty { reqUrlStr = "\(base)\(sep)ac=videolist&t=\(categoryId)&pg=\(page)" }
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
        let items: [VideoItem] = (root["list"] as? [[String: Any]] ?? []).compactMap { o in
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
                sourceId: source.id,
                sourceName: source.name,
                year: String("\(o["vod_year"] ?? "")".prefix(4)),
                status: remarks.isEmpty ? (typeName.isEmpty ? "正片" : typeName) : remarks,
                director: (o["vod_director"] as? String) ?? "",
                genres: typeName.isEmpty ? [] : [typeName],
                description: (o["vod_content"] as? String)?.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression) ?? ""
            )
        }
        return (cats, items, page < pageCount)
    }

    private func fetchMacCmsOrT4Detail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        let base = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let sep = base.contains("?") ? "&" : "?"
        guard let url = URL(string: BookSourceEngine.normalizeUrl("\(base)\(sep)ac=detail&ids=\(item.link)")) else { return (item, []) }
        var req = URLRequest(url: url)
        req.setValue("okhttp/3.15", forHTTPHeaderField: "User-Agent")
        let (data, _) = try await session.data(for: req)
        let text = Self.sanitizeJsonControlCharsInStrings(String(decoding: data, as: UTF8.self))
        guard let jsonData = text.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: jsonData) as? [String: Any],
              let first = (root["list"] as? [[String: Any]])?.first else { return (item, []) }
        let episodes = Self.parsePlayEpisodes(playFrom: (first["vod_play_from"] as? String) ?? "", playUrl: (first["vod_play_url"] as? String) ?? "")
        var updated = item
        if let content = first["vod_content"] as? String, !content.isEmpty {
            updated.description = content.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        }
        return (updated, episodes)
    }

    private func fetchMacCmsXmlFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let base = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let sep = base.contains("?") ? "&" : "?"
        let reqStr: String
        if let q = query, !q.isEmpty {
            let eq = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q
            reqStr = "\(base)\(sep)ac=videolist&wd=\(eq)&pg=\(page)"
        } else if !categoryId.isEmpty { reqStr = "\(base)\(sep)ac=videolist&t=\(categoryId)&pg=\(page)" }
        else { reqStr = "\(base)\(sep)ac=videolist&pg=\(page)" }
        guard let url = URL(string: BookSourceEngine.normalizeUrl(reqStr)) else { return ([], [], false) }
        let (data, _) = try await session.data(from: url)
        guard let doc = try? SwiftSoup.parse(String(decoding: data, as: UTF8.self), "", Parser.xmlParser()) else { return ([], [], false) }
        let cats: [VideoCategory] = ((try? doc.select("class ty").array()) ?? []).compactMap { el in
            let tid = (try? el.attr("id")) ?? ""
            let name = (try? el.text())?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return (!tid.isEmpty && !name.isEmpty) ? VideoCategory(id: tid, name: name) : nil
        }
        let items: [VideoItem] = ((try? doc.select("video").array()) ?? []).compactMap { v in
            let vid = (try? v.select("id").first()?.text())?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let title = (try? v.select("name").first()?.text())?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !vid.isEmpty && !title.isEmpty else { return nil }
            let pic = (try? v.select("pic").first()?.text())?.trimmingCharacters(in: .whitespacesAndNewlines)
            return VideoItem(
                id: "\(source.id):\(vid)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "VD", seed: "\(source.id)|\(vid)"),
                link: vid,
                posterUrl: (pic?.hasPrefix("http") == true) ? pic : nil,
                sourceId: source.id,
                sourceName: source.name,
                year: String(((try? v.select("year").first()?.text()) ?? "").prefix(4)),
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
            ? "\(rootApi)/search?text=\(query!.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? query!)&pg=\(page)"
            : "\(rootApi)/video?tid=\(categoryId.isEmpty ? (cats.first?.id ?? "1") : categoryId)&pg=\(page)"
        guard let url = URL(string: BookSourceEngine.normalizeUrl(targetUrlStr)) else { return (cats, [], false) }
        let (data, _) = try await session.data(from: url)
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return (cats, [], false) }
        let rawList = (obj["list"] as? [[String: Any]]) ?? (obj["data"] as? [[String: Any]]) ?? []
        let items: [VideoItem] = rawList.compactMap { o in
            let vid = "\(o["vod_id"] ?? "")", title = "\(o["vod_name"] ?? "")"
            guard !vid.isEmpty && !title.isEmpty else { return nil }
            let pic = o["vod_pic"] as? String
            return VideoItem(
                id: "\(source.id):\(vid)", title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "VD", seed: "\(source.id)|\(vid)"),
                link: vid, posterUrl: (pic?.hasPrefix("http") == true) ? pic : nil,
                sourceId: source.id, sourceName: source.name,
                year: String("\(o["vod_year"] ?? "")".prefix(4)), status: (o["vod_remarks"] as? String) ?? "正片"
            )
        }
        return (cats, items, items.count >= 12)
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
                let direct = (epUrl.hasPrefix("http") && (epUrl.contains(".m3u8") || epUrl.contains(".mp4"))) ? epUrl : nil
                episodes.append(VideoEpisode(index: idx, name: parts.count > 1 ? parts[0] : "第\(idx + 1)集", url: epUrl, group: gName, directStreamUrl: direct))
                idx += 1
            }
        }
        return (item, episodes)
    }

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

    private func fetchXbpqFeed(source: VideoSource, categoryId: String, page: Int, query: String?) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        guard let rule = await loadXbpqRuleDict(for: source) else { return ([], [], false) }
        let cats: [VideoCategory] = (rule["分类"] ?? "").components(separatedBy: "#").compactMap { seg in
            let parts = seg.components(separatedBy: "$")
            return parts.count >= 2 ? VideoCategory(id: parts[1].trimmingCharacters(in: .whitespaces), name: parts[0].trimmingCharacters(in: .whitespaces)) : nil
        }
        let targetUrl: String
        if let q = query, !q.isEmpty, let st = rule["搜索url"], !st.isEmpty {
            let eq = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q
            targetUrl = st.replacingOccurrences(of: "{wd}", with: eq).replacingOccurrences(of: "{pg}", with: "\(page)")
        } else if let ct = rule["分类url"], !ct.isEmpty {
            let cid = categoryId.isEmpty ? (cats.first?.id ?? "1") : categoryId
            targetUrl = ct.replacingOccurrences(of: "{cateId}", with: cid).replacingOccurrences(of: "{catePg}", with: "\(page)")
                .replacingOccurrences(of: "{area}", with: "").replacingOccurrences(of: "{by}", with: "")
                .replacingOccurrences(of: "{class}", with: "").replacingOccurrences(of: "{lang}", with: "")
                .replacingOccurrences(of: "{letter}", with: "").replacingOccurrences(of: "{year}", with: "")
                .replacingOccurrences(of: ";;ak", with: "")
        } else if let home = rule["主页url"], !home.isEmpty { targetUrl = home } else { return (cats, [], false) }
        guard let url = URL(string: BookSourceEngine.normalizeUrl(targetUrl)) else { return (cats, [], false) }
        var req = URLRequest(url: url)
        req.setValue(rule["请求头"] ?? BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        let (data, resp) = try await session.data(for: req)
        let html = BookSourceEngine.decodeText(data, response: resp)
        let baseUrl = resp.url?.absoluteString ?? targetUrl
        let blocks = Self.extractBetweenAll(html, spec: rule["数组"] ?? "<a&&</a>")
        var items: [VideoItem] = [], seen = Set<String>()
        for blk in blocks {
            let title = Self.extractBetweenFirst(blk, spec: rule["标题"] ?? "title=\"&&\"").replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines)
            let fullLink = BookSourceEngine.resolveUrl(base: baseUrl, relative: (rule["链接前缀"] ?? "") + Self.extractBetweenFirst(blk, spec: rule["链接"] ?? "href=\"&&\""))
            guard !title.isEmpty && !fullLink.isEmpty && seen.insert(fullLink).inserted else { continue }
            var pic = Self.extractBetweenFirst(blk, spec: rule["图片"] ?? "data-original=\"&&\"")
            if !pic.isEmpty { pic = BookSourceEngine.resolveUrl(base: baseUrl, relative: (rule["图片前缀"] ?? "") + pic) }
            items.append(VideoItem(
                id: "\(source.id):\(Self.stableHash(fullLink))", title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "VD", seed: "\(source.id)|\(fullLink)"),
                link: fullLink, posterUrl: pic.hasPrefix("http") ? pic : nil,
                sourceId: source.id, sourceName: source.name, status: "正片"
            ))
        }
        return (cats, items, !items.isEmpty)
    }

    private func fetchXbpqDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let rule = await loadXbpqRuleDict(for: source), let url = URL(string: BookSourceEngine.normalizeUrl(item.link)) else { return (item, []) }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        let (data, resp) = try await session.data(for: req)
        let html = BookSourceEngine.decodeText(data, response: resp)
        let baseUrl = resp.url?.absoluteString ?? item.link
        let playBlocks = Self.extractBetweenAll(html, spec: rule["播放数组"] ?? "<ul&&</ul>")
        var episodes: [VideoEpisode] = [], idx = 0
        for (gIdx, blk) in playBlocks.enumerated() {
            for tag in Self.extractBetweenAll(blk, spec: rule["播放列表"] ?? "<a&&/a>") {
                let fullUrl = BookSourceEngine.resolveUrl(base: baseUrl, relative: (rule["播放链接前缀"] ?? "") + Self.extractBetweenFirst(tag, spec: "href=\"&&\""))
                let title = Self.extractBetweenFirst(tag, spec: ">&&<").replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines)
                if !fullUrl.isEmpty {
                    episodes.append(VideoEpisode(index: idx, name: title.isEmpty ? "第\(idx + 1)集" : title, url: fullUrl, group: "线路 \(gIdx + 1)"))
                    idx += 1
                }
            }
        }
        return (item, episodes)
    }

    // MARK: - AES-128-CBC / 镜像 / 逐 UnicodeScalar JSON 清洗（彻底修复双龙 CRLF 致命 Bug）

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
                list.append("https://raw.githubusercontent.com/\(parts[0])/\(parts[1])")
            }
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
            if base.lowercased().hasSuffix("/m/") { out.append("\(base)111.php\(query)") }
            else if base.lowercased().hasSuffix("/m") { out.append("\(base)/111.php\(query)") }
        }
        return out
    }

    static func extractTextFromRawBytes(_ data: Data) -> String {
        let bytes = [UInt8](data)
        let isImg = (bytes.count >= 4 && bytes[0] == 0x89 && bytes[1] == 0x50) || (bytes.count >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8)
        if isImg {
            for i in 0..<(bytes.count - 2) {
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
           let plain = decryptTvBoxCbcHex(String(working[idx.lowerBound...])) { return plain }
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

    /// 逐 UnicodeScalar 清洗（彻底消灭 Swift Character("\r\n") 合并字素漏掉 CRLF 换行的致命 Bug！）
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
                else if v == 0x5C { out.append(sc); esc = true } // '\'
                else if v == 0x22 { out.append(sc); inStr = false } // '"'
                else if v == 0x0A { out.append("\\"); out.append("n") } // LF
                else if v == 0x0D { } // CR
                else if v == 0x09 { out.append("\\"); out.append("t") } // TAB
                else if v < 0x20 { } // 其他所有 ASCII 控制字符直接剔除
                else { out.append(sc) }
                i += 1
            } else {
                if v == 0x22 { inStr = true; out.append(sc); i += 1 }
                else if v == 0x2F && i + 1 < scalars.count && scalars[i + 1].value == 0x2F { // //
                    i += 2
                    while i < scalars.count && scalars[i].value != 0x0A { i += 1 }
                } else if v == 0x2F && i + 1 < scalars.count && scalars[i + 1].value == 0x2A { // /*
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
                let direct = (url.hasPrefix("http") && (url.contains(".m3u8") || url.contains(".mp4"))) ? url : nil
                out.append(VideoEpisode(index: idx, name: name, url: url, group: group, directStreamUrl: direct))
                idx += 1
            }
        }
        return out
    }
}
