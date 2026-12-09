import CommonCrypto
import Foundation
import SwiftSoup

/// 图书馆 iOS 满血影视解析引擎（v1.2.0）：
/// - 完整支持：苹果 CMS JSON/XML / TVBox T4 / csp_AppYsV2 / csp_XBPQ / B站原生点播 (csp_Bili / csp_BiliGuard) / 豆瓣热播 (csp_Douban / csp_DouDouGuard) / M3U & `#genre#` & JSON 直播单；
/// - 完整支持：中文域名 IDN Punycode、双龙 `/m/111.php` 回退、TVBox 多仓 (`storeHouse`/`urls`) 展开、`**` Base64、以及 `2423...2324` AES-128-CBC 解密；
/// - 完整支持：直播源自定义 `User-Agent` 透传（修复饭太硬虎牙/斗鱼/B站/冰茶与双龙直播）、`group-title` 自动分组、`tvg-logo` 封面提取、防盗链 Header 播放与无头 WKWebView 流嗅探。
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

    // 缓存直播单完整频道列表（避免切分类重复下载 500KB M3U）
    private var liveCache: [String: (categories: [VideoCategory], items: [VideoItem])] = [:]

    // MARK: - 一键导入片源（含 TVBox 多仓展开 + 镜像回退）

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
        throw NSError(domain: "VideoSourceEngine", code: -1, userInfo: [NSLocalizedDescriptionKey: "未解析出 iOS 可用的影视站点或直播源"])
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

        // 4. TVBox 配置全能提取（CMS JSON/XML + T4 + AppYsV2 + XBPQ + B站原生 + 豆瓣热播 + 直播单）
        var out: [VideoSource] = []
        var skippedJar = 0
        var addedDouban = false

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
                        notes: "XBPQ 规则爬虫"
                    ))
                } else if lowApi.contains("csp_bili") {
                    // 饭太硬 csp_BiliGuard & 双龙 csp_Bili：iOS 原生直连 B 站公开接口秒播！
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
                        notes: "豆瓣电影/剧集/动漫/综艺热榜"
                    ))
                } else {
                    skippedJar += 1
                }
            }
        }

        // 5. 提取 TVBox 直播单（完整保留 `ua` 请求头，兼容新旧格式）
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
        case .m3uPlaylist:
            return try await fetchLiveFeed(source: source, categoryId: categoryId, query: query)
        case .biliApi:
            return try await fetchBiliFeed(source: source, categoryId: categoryId, page: page, query: query)
        case .doubanHot:
            return try await fetchDoubanFeed(source: source, categoryId: categoryId, page: page, query: query)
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
        case .m3uPlaylist:
            let ep = VideoEpisode(index: 0, name: item.title, url: item.link, group: item.status, directStreamUrl: item.link)
            return (item, [ep])
        case .biliApi:
            return try await fetchBiliDetail(item: item)
        case .doubanHot:
            // 豆瓣为热榜发现源，直接返回简介，用户在详情页点「全网搜片」一键播放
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

    // MARK: - 解析最终可播放流（防盗链 Header + B站直链 + 直播 UA + 网页嗅探兜底）

    func resolvePlayableStream(episode: VideoEpisode, source: VideoSource) async throws -> PlayableStream? {
        var defaultHeaders: [String: String] = [
            "User-Agent": (source.userAgent?.isEmpty == false) ? source.userAgent! : BookSourceEngine.defaultUserAgent
        ]
        if let ref = BookSourceEngine.sanitizeHeaderValue(source.baseUrl) {
            defaultHeaders["Referer"] = ref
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

    // MARK: - A. 直播源引擎（支持自定义 UA + M3U `group-title`/`tvg-logo` + `#genre#` + JSON 直播单）

    private func fetchLiveFeed(
        source: VideoSource,
        categoryId: String,
        query: String?
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let cached: (categories: [VideoCategory], items: [VideoItem])
        if let hit = liveCache[source.id], !hit.items.isEmpty {
            cached = hit
        } else {
            guard let url = URL(string: BookSourceEngine.normalizeUrl(source.apiUrl)) else {
                return ([], [], false)
            }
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
        // 1. JSON 直播格式（如冰茶 &json=true）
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

        // 2. M3U (#EXTINF 带 group-title / tvg-logo) 与 `#genre#` 文本直播单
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
                // 过滤掉时间戳占位提示行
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

    // MARK: - B. B站原生高清点播引擎（全面复活饭太硬 7 站 + 双龙 25 站！）

    private func loadBiliCategories(for source: VideoSource) async -> [VideoCategory] {
        // 解析 extSpec 里的 json 链接（如 {"json":"https://nos.netease.com/ysf/...txt"}）
        var jsonUrl: String? = nil
        if let ext = source.extSpec?.trimmingCharacters(in: .whitespacesAndNewlines), !ext.isEmpty {
            if ext.hasPrefix("http") {
                jsonUrl = ext
            } else if ext.hasPrefix("{"), let d = ext.data(using: .utf8),
                      let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                      let j = obj["json"] as? String, j.hasPrefix("http") {
                jsonUrl = j
            }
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

        // 若外部 json 不可达，根据站名智能生成实用默认分类关键词，确保 100% 随时可看！
        let cleanedName = source.name
            .replacingOccurrences(of: "┃", with: " ")
            .replacingOccurrences(of: "｜", with: " ")
            .replacingOccurrences(of: "哔哩", with: "")
            .replacingOccurrences(of: "弹幕", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let keyword = cleanedName.unicodeScalars.filter { $0.value >= 0x4E00 && $0.value <= 0x9FFF }
        let baseKw = String(String.UnicodeScalarView(keyword))
        let fallback = baseKw.isEmpty ? "纪录片超清" : baseKw
        return [
            VideoCategory(id: "\(fallback) 超清", name: fallback),
            VideoCategory(id: "纪录片超清", name: "纪录片"),
            VideoCategory(id: "电影解说 4K", name: "电影解说"),
            VideoCategory(id: "演唱会现场 4K", name: "演唱会"),
            VideoCategory(id: "国产动漫合集", name: "动漫合集")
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
        if let q = query?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty {
            kw = q
        } else if !categoryId.isEmpty {
            kw = categoryId
        } else {
            kw = cats.first?.id ?? "纪录片超清"
        }

        let eq = kw.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? kw
        let urlStr = "https://api.bilibili.com/x/web-interface/wbi/search/type?search_type=video&keyword=\(eq)&page=\(page)"
        guard let url = URL(string: urlStr) else { return (cats, [], false) }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.bilibili.com/", forHTTPHeaderField: "Referer")
        req.setValue("buvid3=infoc;", forHTTPHeaderField: "Cookie")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any],
              let list = d["result"] as? [[String: Any]] else {
            return (cats, [], false)
        }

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
            let duration = (o["duration"] as? String) ?? ""
            let author = (o["author"] as? String) ?? ""
            return VideoItem(
                id: "\(source.id):\(bvid)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "BL", seed: bvid),
                link: bvid,
                posterUrl: pic.hasPrefix("http") ? pic : nil,
                sourceId: source.id,
                sourceName: source.name,
                status: duration.isEmpty ? "高清" : duration,
                director: author,
                description: (o["description"] as? String) ?? ""
            )
        }
        return (cats, items, items.count >= 15)
    }

    private func fetchBiliDetail(item: VideoItem) async throws -> (VideoItem, [VideoEpisode]) {
        guard let url = URL(string: "https://api.bilibili.com/x/player/pagelist?bvid=\(item.link)") else {
            return (item, [])
        }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.bilibili.com/", forHTTPHeaderField: "Referer")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = root["data"] as? [[String: Any]] else {
            return (item, [])
        }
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
        let bvid = parts[0], cid = parts[1]
        guard let url = URL(string: "https://api.bilibili.com/x/player/playurl?bvid=\(bvid)&cid=\(cid)&qn=64&fnval=1&platform=html5&high_quality=1") else {
            return nil
        }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.bilibili.com/", forHTTPHeaderField: "Referer")
        req.setValue("buvid3=infoc;", forHTTPHeaderField: "Cookie")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any],
              let durls = d["durl"] as? [[String: Any]],
              let streamStr = durls.first?["url"] as? String,
              let streamUrl = URL(string: streamStr) else {
            return nil
        }
        return PlayableStream(url: streamUrl, headers: [
            "User-Agent": BookSourceEngine.defaultUserAgent,
            "Referer": "https://www.bilibili.com/"
        ])
    }

    // MARK: - C. 豆瓣热播榜原生引擎

    private func fetchDoubanFeed(
        source: VideoSource,
        categoryId: String,
        page: Int,
        query: String?
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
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
        guard let url = URL(string: "https://m.douban.com/rexxar/api/v2/subject_collection/\(colId)/items?start=\(start)&count=18") else {
            return (cats, [], false)
        }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("https://m.douban.com/", forHTTPHeaderField: "Referer")
        let (data, _) = try await session.data(for: req)
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = root["subject_collection_items"] as? [[String: Any]] else {
            return (cats, [], false)
        }
        let items: [VideoItem] = list.compactMap { o in
            let id = "\(o["id"] ?? "")"
            let title = (o["title"] as? String) ?? ""
            guard !id.isEmpty && !title.isEmpty else { return nil }
            let pic = (o["cover"] as? [String: Any])?["url"] as? String
            let rating = (o["rating"] as? [String: Any])?["value"] as? Double ?? 0
            let info = (o["card_subtitle"] as? String) ?? ""
            let year = (o["year"] as? String) ?? ""
            return VideoItem(
                id: "\(source.id):\(id)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "DB", seed: id),
                link: id,
                posterUrl: pic,
                sourceId: source.id,
                sourceName: source.name,
                year: year,
                status: rating > 0 ? String(format: "豆瓣 %.1f", rating) : "热播",
                description: info
            )
        }
        return (cats, items, items.count >= 18)
    }

    // MARK: - 1. 苹果 CMS JSON & TVBox T4

    private func fetchMacCmsOrT4Feed(
        source: VideoSource,
        categoryId: String,
        page: Int,
        query: String?
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let base = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let sep = base.contains("?") ? "&" : "?"
        let reqUrlStr: String
        if source.kind == .tvboxT4 {
            if let q = query, !q.isEmpty {
                let eq = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q
                reqUrlStr = "\(base)\(sep)wd=\(eq)&pg=\(page)"
            } else if !categoryId.isEmpty {
                reqUrlStr = "\(base)\(sep)ac=list&t=\(categoryId)&pg=\(page)"
            } else {
                reqUrlStr = "\(base)\(sep)ac=list&pg=\(page)"
            }
        } else {
            if let q = query, !q.isEmpty {
                let eq = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q
                reqUrlStr = "\(base)\(sep)ac=videolist&wd=\(eq)&pg=\(page)"
            } else if !categoryId.isEmpty {
                reqUrlStr = "\(base)\(sep)ac=videolist&t=\(categoryId)&pg=\(page)"
            } else {
                reqUrlStr = "\(base)\(sep)ac=videolist&pg=\(page)"
            }
        }

        guard let url = URL(string: BookSourceEngine.normalizeUrl(reqUrlStr)) else { return ([], [], false) }
        var req = URLRequest(url: url)
        req.setValue("okhttp/3.15", forHTTPHeaderField: "User-Agent")
        let (data, _) = try await session.data(for: req)
        let text = Self.sanitizeJsonControlCharsInStrings(String(decoding: data, as: UTF8.self))
        guard let jsonData = text.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: jsonData) as? [String: Any] else {
            return ([], [], false)
        }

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
            let year = "\(o["vod_year"] ?? "")".trimmingCharacters(in: .whitespacesAndNewlines)
            let typeName = (o["type_name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return VideoItem(
                id: "\(source.id):\(vid)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "VD", seed: "\(source.id)|\(vid)"),
                link: vid,
                posterUrl: (pic?.hasPrefix("http") == true) ? pic : nil,
                sourceId: source.id,
                sourceName: source.name,
                year: String(year.prefix(4)),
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
        let reqStr = "\(base)\(sep)ac=detail&ids=\(item.link)"
        guard let url = URL(string: BookSourceEngine.normalizeUrl(reqStr)) else { return (item, []) }
        var req = URLRequest(url: url)
        req.setValue("okhttp/3.15", forHTTPHeaderField: "User-Agent")
        let (data, _) = try await session.data(for: req)
        let text = Self.sanitizeJsonControlCharsInStrings(String(decoding: data, as: UTF8.self))
        guard let jsonData = text.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: jsonData) as? [String: Any],
              let first = (root["list"] as? [[String: Any]])?.first else {
            return (item, [])
        }
        let playFrom = (first["vod_play_from"] as? String) ?? ""
        let playUrl = (first["vod_play_url"] as? String) ?? ""
        let episodes = Self.parsePlayEpisodes(playFrom: playFrom, playUrl: playUrl)
        var updated = item
        if let content = first["vod_content"] as? String, !content.isEmpty {
            updated.description = content.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        }
        return (updated, episodes)
    }

    // MARK: - 2. 苹果 CMS XML (`type=0`)

    private func fetchMacCmsXmlFeed(
        source: VideoSource,
        categoryId: String,
        page: Int,
        query: String?
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let base = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let sep = base.contains("?") ? "&" : "?"
        let reqStr: String
        if let q = query, !q.isEmpty {
            let eq = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q
            reqStr = "\(base)\(sep)ac=videolist&wd=\(eq)&pg=\(page)"
        } else if !categoryId.isEmpty {
            reqStr = "\(base)\(sep)ac=videolist&t=\(categoryId)&pg=\(page)"
        } else {
            reqStr = "\(base)\(sep)ac=videolist&pg=\(page)"
        }
        guard let url = URL(string: BookSourceEngine.normalizeUrl(reqStr)) else { return ([], [], false) }
        let (data, _) = try await session.data(from: url)
        let xml = String(decoding: data, as: UTF8.self)
        guard let doc = try? SwiftSoup.parse(xml, "", Parser.xmlParser()) else { return ([], [], false) }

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
            let note = (try? v.select("note").first()?.text())?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let year = (try? v.select("year").first()?.text())?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let typeName = (try? v.select("type").first()?.text())?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return VideoItem(
                id: "\(source.id):\(vid)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "VD", seed: "\(source.id)|\(vid)"),
                link: vid,
                posterUrl: (pic?.hasPrefix("http") == true) ? pic : nil,
                sourceId: source.id,
                sourceName: source.name,
                year: String(year.prefix(4)),
                status: note.isEmpty ? (typeName.isEmpty ? "正片" : typeName) : note,
                description: (try? v.select("des").first()?.text()) ?? ""
            )
        }
        let pageCount = Int((try? doc.select("list").first()?.attr("pagecount")) ?? "1") ?? 1
        return (cats, items, page < pageCount)
    }

    private func fetchMacCmsXmlDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        let base = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let sep = base.contains("?") ? "&" : "?"
        guard let url = URL(string: BookSourceEngine.normalizeUrl("\(base)\(sep)ac=videolist&ids=\(item.link)")) else {
            return (item, [])
        }
        let (data, _) = try await session.data(from: url)
        let xml = String(decoding: data, as: UTF8.self)
        guard let doc = try? SwiftSoup.parse(xml, "", Parser.xmlParser()),
              let v = try? doc.select("video").first() else { return (item, []) }

        var flags: [String] = []
        var blocks: [String] = []
        for dd in ((try? v.select("dl dd").array()) ?? []) {
            flags.append((try? dd.attr("flag")) ?? "线路")
            blocks.append((try? dd.text()) ?? "")
        }
        let episodes = Self.parsePlayEpisodes(playFrom: flags.joined(separator: "$$$"), playUrl: blocks.joined(separator: "$$$"))
        var updated = item
        if let des = try? v.select("des").first()?.text(), !des.isEmpty {
            updated.description = des
        }
        return (updated, episodes)
    }

    // MARK: - 3. `csp_AppYsV2` 原生解析

    private func fetchAppYsV2Feed(
        source: VideoSource,
        categoryId: String,
        page: Int,
        query: String?
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        let rootApi = source.apiUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        var cats: [VideoCategory] = []

        if page == 1 && (query ?? "").isEmpty, let navUrl = URL(string: "\(rootApi)/nav") {
            if let (d, _) = try? await session.data(from: navUrl),
               let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
               let list = (obj["list"] ?? obj["data"]) as? [[String: Any]] {
                cats = list.compactMap { c in
                    let id = "\(c["type_id"] ?? "")"
                    let name = "\(c["type_name"] ?? "")"
                    return (!id.isEmpty && !name.isEmpty) ? VideoCategory(id: id, name: name) : nil
                }
            }
        }

        let targetUrlStr: String
        if let q = query, !q.isEmpty {
            let eq = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q
            targetUrlStr = "\(rootApi)/search?text=\(eq)&pg=\(page)"
        } else {
            let tid = categoryId.isEmpty ? (cats.first?.id ?? "1") : categoryId
            targetUrlStr = "\(rootApi)/video?tid=\(tid)&pg=\(page)"
        }
        guard let url = URL(string: BookSourceEngine.normalizeUrl(targetUrlStr)) else { return (cats, [], false) }
        let (data, _) = try await session.data(from: url)
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return (cats, [], false) }
        let rawList = (obj["list"] as? [[String: Any]]) ?? (obj["data"] as? [[String: Any]]) ?? []
        let items: [VideoItem] = rawList.compactMap { o in
            let vid = "\(o["vod_id"] ?? "")"
            let title = "\(o["vod_name"] ?? "")"
            guard !vid.isEmpty && !title.isEmpty else { return nil }
            let pic = o["vod_pic"] as? String
            return VideoItem(
                id: "\(source.id):\(vid)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "VD", seed: "\(source.id)|\(vid)"),
                link: vid,
                posterUrl: (pic?.hasPrefix("http") == true) ? pic : nil,
                sourceId: source.id,
                sourceName: source.name,
                year: String("\(o["vod_year"] ?? "")".prefix(4)),
                status: (o["vod_remarks"] as? String) ?? "正片"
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

        var episodes: [VideoEpisode] = []
        var idx = 0
        if let urlGroups = d["vod_url_with_player"] as? [[String: Any]] {
            for g in urlGroups {
                let gName = (g["name"] as? String) ?? (g["code"] as? String) ?? "线路"
                let urlStr = (g["url"] as? String) ?? ""
                for entry in urlStr.components(separatedBy: "#") where !entry.isEmpty {
                    let parts = entry.components(separatedBy: "$")
                    let epName = parts.count > 1 ? parts[0] : "第\(idx + 1)集"
                    let epUrl = parts.count > 1 ? parts[1] : entry
                    let direct = (epUrl.hasPrefix("http") && (epUrl.contains(".m3u8") || epUrl.contains(".mp4"))) ? epUrl : nil
                    episodes.append(VideoEpisode(index: idx, name: epName, url: epUrl, group: gName, directStreamUrl: direct))
                    idx += 1
                }
            }
        }
        var updated = item
        if let content = d["vod_content"] as? String, !content.isEmpty {
            updated.description = content.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        }
        return (updated, episodes)
    }

    // MARK: - 4. `csp_XBPQ` 网页规则爬虫（自动切 CDN 镜像）

    private func loadXbpqRuleDict(for source: VideoSource) async -> [String: String]? {
        guard let ext = source.extSpec?.trimmingCharacters(in: .whitespacesAndNewlines), !ext.isEmpty else { return nil }
        var jsonRaw = ext
        if ext.hasPrefix("http://") || ext.hasPrefix("https://") {
            var fetched: String? = nil
            for cand in Self.expandCdnMirrors(ext) {
                if let u = URL(string: BookSourceEngine.normalizeUrl(cand)),
                   let (data, resp) = try? await session.data(from: u),
                   (resp as? HTTPURLResponse)?.statusCode == 200 {
                    fetched = String(decoding: data, as: UTF8.self)
                    break
                }
            }
            guard let ok = fetched else { return nil }
            jsonRaw = ok
        }
        let clean = Self.sanitizeJsonControlCharsInStrings(jsonRaw)
        guard let d = clean.data(using: .utf8),
              let dict = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return nil }
        var out: [String: String] = [:]
        for (k, v) in dict { out[k] = "\(v)" }
        return out
    }

    private func fetchXbpqFeed(
        source: VideoSource,
        categoryId: String,
        page: Int,
        query: String?
    ) async throws -> (categories: [VideoCategory], items: [VideoItem], hasMore: Bool) {
        guard let rule = await loadXbpqRuleDict(for: source) else { return ([], [], false) }
        let cats: [VideoCategory] = (rule["分类"] ?? "")
            .components(separatedBy: "#")
            .compactMap { seg in
                let parts = seg.components(separatedBy: "$")
                guard parts.count >= 2 else { return nil }
                return VideoCategory(id: parts[1].trimmingCharacters(in: .whitespaces), name: parts[0].trimmingCharacters(in: .whitespaces))
            }

        let targetUrl: String
        if let q = query, !q.isEmpty, let searchTpl = rule["搜索url"], !searchTpl.isEmpty {
            let eq = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q
            targetUrl = searchTpl
                .replacingOccurrences(of: "{wd}", with: eq)
                .replacingOccurrences(of: "{pg}", with: "\(page)")
        } else if let catTpl = rule["分类url"], !catTpl.isEmpty {
            let cid = categoryId.isEmpty ? (cats.first?.id ?? "1") : categoryId
            targetUrl = catTpl
                .replacingOccurrences(of: "{cateId}", with: cid)
                .replacingOccurrences(of: "{catePg}", with: "\(page)")
                .replacingOccurrences(of: "{area}", with: "")
                .replacingOccurrences(of: "{by}", with: "")
                .replacingOccurrences(of: "{class}", with: "")
                .replacingOccurrences(of: "{lang}", with: "")
                .replacingOccurrences(of: "{letter}", with: "")
                .replacingOccurrences(of: "{year}", with: "")
                .replacingOccurrences(of: ";;ak", with: "")
        } else if let home = rule["主页url"], !home.isEmpty {
            targetUrl = home
        } else {
            return (cats, [], false)
        }

        guard let url = URL(string: BookSourceEngine.normalizeUrl(targetUrl)) else { return (cats, [], false) }
        var req = URLRequest(url: url)
        req.setValue(rule["请求头"] ?? BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        let (data, resp) = try await session.data(for: req)
        let html = BookSourceEngine.decodeText(data, response: resp)
        let baseUrl = resp.url?.absoluteString ?? targetUrl

        let arraySpec = rule["数组"] ?? "<a&&</a>"
        let blocks = Self.extractBetweenAll(html, spec: arraySpec)
        let titleSpec = rule["标题"] ?? "title=\"&&\""
        let linkSpec = rule["链接"] ?? "href=\"&&\""
        let picSpec = rule["图片"] ?? "data-original=\"&&\""
        let subSpec = rule["副标题"] ?? ""
        let linkPrefix = rule["链接前缀"] ?? ""
        let picPrefix = rule["图片前缀"] ?? ""

        var items: [VideoItem] = []
        var seen = Set<String>()
        for blk in blocks {
            let title = Self.extractBetweenFirst(blk, spec: titleSpec)
                .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            let rawLink = Self.extractBetweenFirst(blk, spec: linkSpec)
            let fullLink = BookSourceEngine.resolveUrl(base: baseUrl, relative: linkPrefix + rawLink)
            guard !title.isEmpty, !fullLink.isEmpty, seen.insert(fullLink).inserted else { continue }
            var pic = Self.extractBetweenFirst(blk, spec: picSpec)
            if !pic.isEmpty { pic = BookSourceEngine.resolveUrl(base: baseUrl, relative: picPrefix + pic) }
            let sub = subSpec.isEmpty ? "正片" : Self.extractBetweenFirst(blk, spec: subSpec)
                .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            items.append(VideoItem(
                id: "\(source.id):\(Self.stableHash(fullLink))",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "VD", seed: "\(source.id)|\(fullLink)"),
                link: fullLink,
                posterUrl: pic.hasPrefix("http") ? pic : nil,
                sourceId: source.id,
                sourceName: source.name,
                status: sub.isEmpty ? "正片" : sub
            ))
        }
        return (cats, items, !items.isEmpty)
    }

    private func fetchXbpqDetail(item: VideoItem, source: VideoSource) async throws -> (VideoItem, [VideoEpisode]) {
        guard let rule = await loadXbpqRuleDict(for: source),
              let url = URL(string: BookSourceEngine.normalizeUrl(item.link)) else { return (item, []) }
        var req = URLRequest(url: url)
        req.setValue(BookSourceEngine.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        let (data, resp) = try await session.data(for: req)
        let html = BookSourceEngine.decodeText(data, response: resp)
        let baseUrl = resp.url?.absoluteString ?? item.link

        let playArraySpec = rule["播放数组"] ?? "<ul&&</ul>"
        let playListSpec = rule["播放列表"] ?? "<a&&/a>"
        let lineArraySpec = rule["线路数组"] ?? ""
        let lineTitleSpec = rule["线路标题"] ?? ">&&<"
        let playLinkPrefix = rule["播放链接前缀"] ?? ""

        let lineNames: [String] = lineArraySpec.isEmpty ? [] : Self.extractBetweenAll(html, spec: lineArraySpec).map {
            Self.extractBetweenFirst($0, spec: lineTitleSpec)
                .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
                .trimmingCharacters(in: .whitespacesAndNewlines)
        }
        let playBlocks = Self.extractBetweenAll(html, spec: playArraySpec)
        var episodes: [VideoEpisode] = []
        var idx = 0
        for (gIdx, blk) in playBlocks.enumerated() {
            let gName = gIdx < lineNames.count && !lineNames[gIdx].isEmpty ? lineNames[gIdx] : "线路 \(gIdx + 1)"
            let epTags = Self.extractBetweenAll(blk, spec: playListSpec)
            for tag in epTags {
                let href = Self.extractBetweenFirst(tag, spec: "href=\"&&\"")
                let title = Self.extractBetweenFirst(tag, spec: ">&&<")
                    .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                let fullUrl = BookSourceEngine.resolveUrl(base: baseUrl, relative: playLinkPrefix + href)
                if !fullUrl.isEmpty {
                    episodes.append(VideoEpisode(
                        index: idx,
                        name: title.isEmpty ? "第\(idx + 1)集" : title,
                        url: fullUrl,
                        group: gName
                    ))
                    idx += 1
                }
            }
        }
        var updated = item
        if let descSpec = rule["简介"], !descSpec.isEmpty {
            let desc = Self.extractBetweenFirst(html, spec: descSpec)
                .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            if !desc.isEmpty { updated.description = desc }
        }
        return (updated, episodes)
    }

    // MARK: - 通用镜像、解密与清理工具

    static func expandCdnMirrors(_ rawUrl: String) -> [String] {
        var list = [rawUrl]
        if rawUrl.contains("cdn.jsdmirror.com/gh/") {
            let tail = rawUrl.components(separatedBy: "cdn.jsdmirror.com/gh/").last ?? ""
            let parts = tail.components(separatedBy: "@")
            if parts.count == 2 {
                let repo = parts[0]
                let rest = parts[1]
                list.append("https://gh-proxy.com/https://raw.githubusercontent.com/\(repo)/\(rest)")
                list.append("https://raw.githubusercontent.com/\(repo)/\(rest)")
            }
        }
        return list
    }

    private static func extractBetweenAll(_ text: String, spec: String) -> [String] {
        let parts = spec.components(separatedBy: "&&")
        guard parts.count >= 2 else { return [] }
        let startTok = parts[0]
        let endTok = parts[1]
        guard !startTok.isEmpty, !endTok.isEmpty else { return [] }
        var results: [String] = []
        var searchStart = text.startIndex
        while let r1 = text.range(of: startTok, range: searchStart..<text.endIndex),
              let r2 = text.range(of: endTok, range: r1.upperBound..<text.endIndex) {
            results.append(String(text[r1.upperBound..<r2.lowerBound]))
            searchStart = r2.upperBound
            if results.count >= 250 { break }
        }
        return results
    }

    private static func extractBetweenFirst(_ text: String, spec: String) -> String {
        for alt in spec.components(separatedBy: "||") {
            if let first = extractBetweenAll(text, spec: alt).first, !first.isEmpty {
                return first
            }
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
            } else if base.lowercased().hasSuffix("/m") {
                out.append("\(base)/111.php\(query)")
            }
        }
        return out
    }

    static func extractTextFromRawBytes(_ data: Data) -> String {
        let bytes = [UInt8](data)
        let isImg = (bytes.count >= 4 && bytes[0] == 0x89 && bytes[1] == 0x50) ||
            (bytes.count >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8)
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
           let plain = decryptTvBoxCbcHex(String(working[idx.lowerBound...])) {
            return plain
        }
        return working
    }

    static func decryptTvBoxCbcHex(_ hexRaw: String) -> String? {
        let hex = hexRaw.replacingOccurrences(of: "\\s+", with: "", options: .regularExpression).lowercased()
        guard hex.hasPrefix("2423"), let sepRange = hex.range(of: "2324"), hex.count > 40 else { return nil }
        guard let fullData = hexToData(hex),
              let fullStr = String(data: fullData, encoding: .utf8)?.lowercased(),
              let keyStart = fullStr.range(of: "$#"),
              let keyEnd = fullStr.range(of: "#$"),
              fullStr.count >= 13 else { return nil }

        let keyRaw = String(fullStr[keyStart.upperBound..<keyEnd.lowerBound])
        let ivRaw = String(fullStr.suffix(13))
        let key16 = padRightZero16(keyRaw)
        let iv16 = padRightZero16(ivRaw)

        let cipherEnd = hex.index(hex.endIndex, offsetBy: -26)
        guard sepRange.upperBound < cipherEnd,
              let cipherData = hexToData(String(hex[sepRange.upperBound..<cipherEnd])),
              let keyBytes = key16.data(using: .utf8),
              let ivBytes = iv16.data(using: .utf8) else { return nil }

        var outBuffer = [UInt8](repeating: 0, count: cipherData.count + kCCBlockSizeAES128)
        var outLen: size_t = 0
        let status = cipherData.withUnsafeBytes { cPtr in
            keyBytes.withUnsafeBytes { kPtr in
                ivBytes.withUnsafeBytes { iPtr in
                    CCCrypt(
                        CCOperation(kCCDecrypt),
                        CCAlgorithm(kCCAlgorithmAES),
                        CCOptions(kCCOptionPKCS7Padding),
                        kPtr.baseAddress, kCCKeySizeAES128,
                        iPtr.baseAddress,
                        cPtr.baseAddress, cipherData.count,
                        &outBuffer, outBuffer.count,
                        &outLen
                    )
                }
            }
        }
        guard status == kCCSuccess else { return nil }
        return String(decoding: outBuffer.prefix(outLen), as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func padRightZero16(_ s: String) -> String {
        s.count >= 16 ? String(s.prefix(16)) : s + String(repeating: "0", count: 16 - s.count)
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

    /// 严格清理 JSON 字符串内部所有未转义控制字符（< 0x20）与 // /* 注释、尾随逗号
    static func sanitizeJsonControlCharsInStrings(_ raw: String) -> String {
        var out = ""
        out.reserveCapacity(raw.count)
        var inStr = false
        var esc = false
        let chars = Array(raw)
        var i = 0
        while i < chars.count {
            let c = chars[i]
            if inStr {
                if esc { out.append(c); esc = false }
                else if c == "\\" { out.append(c); esc = true }
                else if c == "\"" { out.append(c); inStr = false }
                else if c == "\n" { out.append("\\n") }
                else if c == "\r" { }
                else if c == "\t" { out.append("\\t") }
                else if let ascii = c.asciiValue, ascii < 0x20 { }
                else { out.append(c) }
                i += 1
            } else {
                if c == "\"" { inStr = true; out.append(c); i += 1 }
                else if c == "/" && i + 1 < chars.count && chars[i + 1] == "/" {
                    i += 2
                    while i < chars.count && chars[i] != "\n" { i += 1 }
                } else if c == "/" && i + 1 < chars.count && chars[i + 1] == "*" {
                    i += 2
                    while i + 1 < chars.count && !(chars[i] == "*" && chars[i + 1] == "/") { i += 1 }
                    i = min(chars.count, i + 2)
                } else {
                    out.append(c)
                    i += 1
                }
            }
        }
        return out.replacingOccurrences(of: ",\\s*([\\]\\}])", with: "$1", options: .regularExpression)
    }

    static func parsePlayEpisodes(playFrom: String, playUrl: String) -> [VideoEpisode] {
        let groups = playFrom.components(separatedBy: "$$$")
        let blocks = playUrl.components(separatedBy: "$$$")
        var out: [VideoEpisode] = []
        var idx = 0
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
