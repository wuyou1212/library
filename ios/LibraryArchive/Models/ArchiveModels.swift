import Foundation

// MARK: - 媒介类型与筛选

enum MediaType: String, Codable, CaseIterable, Identifiable {
    case novel = "NOVEL"
    case comic = "COMIC"

    var id: String { rawValue }
    var label: String { self == .novel ? "小说" : "漫画" }
    var codePrefix: String { self == .novel ? "NV" : "CM" }
}

enum MediaFilter: String, Codable, CaseIterable, Identifiable {
    case all = "ALL"
    case novel = "NOVEL"
    case comic = "COMIC"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .all: return "全部"
        case .novel: return "小说"
        case .comic: return "漫画"
        }
    }
}

enum CatalogViewMode: String, Codable {
    case grid = "GRID"
    case list = "LIST"
}

enum BookSortOption: String, Codable, CaseIterable, Identifiable {
    case recentRead = "RECENT_READ"
    case recentAdded = "RECENT_ADDED"
    case titleAsc = "TITLE_ASC"
    case catalogCode = "CATALOG_CODE"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .recentRead: return "最近阅读"
        case .recentAdded: return "最近添加"
        case .titleAsc: return "按书名"
        case .catalogCode: return "按编号"
        }
    }
}

enum SearchMatchMode: String, Codable, CaseIterable, Identifiable {
    case smart = "SMART"
    case exactTitle = "EXACT_TITLE"
    case authorOnly = "AUTHOR_ONLY"
    case rawAll = "RAW_ALL"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .smart: return "智能相关"
        case .exactTitle: return "精确书名"
        case .authorOnly: return "仅搜作者"
        case .rawAll: return "全部原始"
        }
    }
}

enum SearchSortMode: String, Codable, CaseIterable, Identifiable {
    case relevance = "RELEVANCE"
    case sourceCount = "SOURCE_COUNT"
    case sourceWeight = "SOURCE_WEIGHT"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .relevance: return "相关度"
        case .sourceCount: return "多源优先"
        case .sourceWeight: return "书源权重"
        }
    }
}

struct AggregatedSearchBook: Identifiable, Hashable {
    var id: String { groupKey }
    var groupKey: String
    var primary: BookItem
    var variants: [BookItem]
    var relevanceScore: Int

    var sourceCount: Int { variants.count }
}

enum ComicReadingMode: String, Codable, CaseIterable, Identifiable {
    case verticalStrip = "VERTICAL_STRIP"
    case horizontalLTR = "HORIZONTAL_LTR"
    case horizontalRTL = "HORIZONTAL_RTL"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .verticalStrip: return "条漫连续"
        case .horizontalLTR: return "左右翻页"
        case .horizontalRTL: return "日漫右翻"
        }
    }
}

enum ReaderPaperTheme: String, Codable, CaseIterable, Identifiable {
    case archival = "ARCHIVAL"
    case linen = "LINEN"
    case mist = "MIST"
    case sage = "SAGE"
    case ink = "INK"
    case nightBlue = "NIGHT_BLUE"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .archival: return "素白"
        case .linen: return "宣纸"
        case .mist: return "冷灰"
        case .sage: return "青纸"
        case .ink: return "夜墨"
        case .nightBlue: return "子夜"
        }
    }

    var bgHex: UInt32 {
        switch self {
        case .archival: return 0xF7F6F2
        case .linen: return 0xF3EDE2
        case .mist: return 0xECEEF0
        case .sage: return 0xE8EEE7
        case .ink: return 0x151514
        case .nightBlue: return 0x0F141C
        }
    }

    var fgHex: UInt32 {
        switch self {
        case .archival: return 0x181816
        case .linen: return 0x262018
        case .mist: return 0x1A1E24
        case .sage: return 0x1B241E
        case .ink: return 0xE6E4DC
        case .nightBlue: return 0xDCE3EE
        }
    }
}

// MARK: - 网页认证重试路由目标（1:1 对齐 Android AuthRetryTarget）

enum WebAuthRetryTarget: Hashable {
    case none
    case sourceCheck(String)
    case discover(MediaType)
    case bookDetail
    case readerChapter
    case cloudConfig(CloudDriveProvider?)
    case videoFeed
}

// MARK: - 书籍与章节

struct BookItem: Codable, Identifiable, Hashable {
    var id: String
    var title: String
    var author: String
    var mediaType: MediaType
    var status: String = "连载中"
    var catalogCode: String
    var category: String = "推荐"
    var description: String = ""
    var coverUrl: String?
    var coverReferer: String?
    var coverFilePath: String? = nil
    var sourceId: String
    var sourceName: String
    var bookUrl: String
    var tocUrl: String = ""
    var latestChapter: String = ""
    var wordCount: String = ""
    var inShelf: Bool = false
    var isLocal: Bool = false
    var localFilePath: String?
    var localFormat: String = ""
    var lastChapterIndex: Int = 0
    var lastChapterTitle: String = ""
    var totalChapters: Int = 0
    var lastReadAt: TimeInterval = 0
    var shelfGroup: String = "未分类"
    var addedAt: TimeInterval = 0

    var displayLocalFormat: String {
        if !localFormat.isEmpty { return localFormat.uppercased() }
        if let p = localFilePath {
            let ext = URL(fileURLWithPath: p).pathExtension.uppercased()
            if !ext.isEmpty { return ext }
        }
        return mediaType == .comic ? "CBZ" : "TXT"
    }

    init(
        id: String,
        title: String,
        author: String,
        mediaType: MediaType,
        status: String = "连载中",
        catalogCode: String,
        category: String = "推荐",
        description: String = "",
        coverUrl: String? = nil,
        coverReferer: String? = nil,
        coverFilePath: String? = nil,
        sourceId: String,
        sourceName: String,
        bookUrl: String,
        tocUrl: String = "",
        latestChapter: String = "",
        wordCount: String = "",
        inShelf: Bool = false,
        isLocal: Bool = false,
        localFilePath: String? = nil,
        localFormat: String = "",
        lastChapterIndex: Int = 0,
        lastChapterTitle: String = "",
        totalChapters: Int = 0,
        lastReadAt: TimeInterval = 0,
        shelfGroup: String = "未分类",
        addedAt: TimeInterval = 0
    ) {
        self.id = id
        self.title = title
        self.author = author
        self.mediaType = mediaType
        self.status = status
        self.catalogCode = catalogCode
        self.category = category
        self.description = description
        self.coverUrl = coverUrl
        self.coverReferer = coverReferer
        self.coverFilePath = coverFilePath
        self.sourceId = sourceId
        self.sourceName = sourceName
        self.bookUrl = bookUrl
        self.tocUrl = tocUrl
        self.latestChapter = latestChapter
        self.wordCount = wordCount
        self.inShelf = inShelf
        self.isLocal = isLocal
        self.localFilePath = localFilePath
        self.localFormat = localFormat
        self.lastChapterIndex = lastChapterIndex
        self.lastChapterTitle = lastChapterTitle
        self.totalChapters = totalChapters
        self.lastReadAt = lastReadAt
        self.shelfGroup = shelfGroup
        self.addedAt = addedAt
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.id = (try? c.decode(String.self, forKey: .id)) ?? UUID().uuidString
        self.title = (try? c.decode(String.self, forKey: .title)) ?? "未命名"
        self.author = (try? c.decode(String.self, forKey: .author)) ?? "佚名"
        self.mediaType = (try? c.decode(MediaType.self, forKey: .mediaType)) ?? .novel
        self.status = (try? c.decodeIfPresent(String.self, forKey: .status)) ?? "连载中"
        self.catalogCode = (try? c.decodeIfPresent(String.self, forKey: .catalogCode)) ?? "NV-00001"
        self.category = (try? c.decodeIfPresent(String.self, forKey: .category)) ?? "推荐"
        self.description = (try? c.decodeIfPresent(String.self, forKey: .description)) ?? ""
        self.coverUrl = try? c.decodeIfPresent(String.self, forKey: .coverUrl)
        self.coverReferer = try? c.decodeIfPresent(String.self, forKey: .coverReferer)
        self.coverFilePath = try? c.decodeIfPresent(String.self, forKey: .coverFilePath)
        self.sourceId = (try? c.decodeIfPresent(String.self, forKey: .sourceId)) ?? ""
        self.sourceName = (try? c.decodeIfPresent(String.self, forKey: .sourceName)) ?? ""
        self.bookUrl = (try? c.decodeIfPresent(String.self, forKey: .bookUrl)) ?? ""
        self.tocUrl = (try? c.decodeIfPresent(String.self, forKey: .tocUrl)) ?? ""
        self.latestChapter = (try? c.decodeIfPresent(String.self, forKey: .latestChapter)) ?? ""
        self.wordCount = (try? c.decodeIfPresent(String.self, forKey: .wordCount)) ?? ""
        self.inShelf = (try? c.decodeIfPresent(Bool.self, forKey: .inShelf)) ?? false
        self.isLocal = (try? c.decodeIfPresent(Bool.self, forKey: .isLocal)) ?? false
        self.localFilePath = try? c.decodeIfPresent(String.self, forKey: .localFilePath)
        self.localFormat = (try? c.decodeIfPresent(String.self, forKey: .localFormat)) ?? ""
        self.lastChapterIndex = (try? c.decodeIfPresent(Int.self, forKey: .lastChapterIndex)) ?? 0
        self.lastChapterTitle = (try? c.decodeIfPresent(String.self, forKey: .lastChapterTitle)) ?? ""
        self.totalChapters = (try? c.decodeIfPresent(Int.self, forKey: .totalChapters)) ?? 0
        self.lastReadAt = (try? c.decodeIfPresent(TimeInterval.self, forKey: .lastReadAt)) ?? 0
        self.shelfGroup = (try? c.decodeIfPresent(String.self, forKey: .shelfGroup)) ?? "未分类"
        self.addedAt = (try? c.decodeIfPresent(TimeInterval.self, forKey: .addedAt)) ?? self.lastReadAt
    }
}

struct ChapterItem: Codable, Identifiable, Hashable {
    var id: String { "\(index):\(url)" }
    var index: Int
    var title: String
    var url: String
    var isVolume: Bool = false
    var isVip: Bool = false
    var updateTime: String = ""

    init(index: Int, title: String, url: String, isVolume: Bool = false, isVip: Bool = false, updateTime: String = "") {
        self.index = index
        self.title = title
        self.url = url
        self.isVolume = isVolume
        self.isVip = isVip
        self.updateTime = updateTime
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.index = (try? c.decode(Int.self, forKey: .index)) ?? 0
        self.title = (try? c.decode(String.self, forKey: .title)) ?? ""
        self.url = (try? c.decode(String.self, forKey: .url)) ?? ""
        self.isVolume = (try? c.decodeIfPresent(Bool.self, forKey: .isVolume)) ?? false
        self.isVip = (try? c.decodeIfPresent(Bool.self, forKey: .isVip)) ?? false
        self.updateTime = (try? c.decodeIfPresent(String.self, forKey: .updateTime)) ?? ""
    }
}

/// 漫画单页图像条目（支持逐页自定义 Referer/Header 与本地文件路径）
struct ComicPageItem: Identifiable, Hashable {
    var id: String { "\(index):\(url):\(localPath ?? "")" }
    var index: Int
    var url: String
    var headers: [String: String] = [:]
    var localPath: String? = nil

    var referer: String? {
        headers["Referer"] ?? headers["referer"]
    }
}

// MARK: - Legado 3.0 全字段兼容书源模型（与 Android 端 JSON 字段 100% 互通，永不丢字段）

struct LegadoSearchRule: Codable, Hashable {
    var checkKeyWord: String?
    var bookList: String?
    var name: String?
    var author: String?
    var intro: String?
    var kind: String?
    var lastChapter: String?
    var updateTime: String?
    var bookUrl: String?
    var coverUrl: String?
    var wordCount: String?
}

struct LegadoExploreRule: Codable, Hashable {
    var bookList: String?
    var name: String?
    var author: String?
    var intro: String?
    var kind: String?
    var lastChapter: String?
    var updateTime: String?
    var bookUrl: String?
    var coverUrl: String?
    var wordCount: String?
}

struct LegadoBookInfoRule: Codable, Hashable {
    var `init`: String?
    var name: String?
    var author: String?
    var intro: String?
    var kind: String?
    var lastChapter: String?
    var coverUrl: String?
    var tocUrl: String?
    var wordCount: String?
    var canReName: String?
    var downloadUrls: String?
}

struct LegadoTocRule: Codable, Hashable {
    var preUpdateJs: String?
    var chapterList: String?
    var chapterName: String?
    var chapterUrl: String?
    var formatJs: String?
    var isVolume: String?
    var isVip: String?
    var isPay: String?
    var updateTime: String?
    var nextTocUrl: String?
}

struct LegadoContentRule: Codable, Hashable {
    var content: String?
    var title: String?
    var nextContentUrl: String?
    var webJs: String?
    var sourceRegex: String?
    var replaceRegex: String?
    var imageStyle: String?
    var imageDecode: String?
    var payAction: String?
}

struct LegadoBookSource: Codable, Identifiable, Hashable {
    var id: String { bookSourceUrl }
    var bookSourceUrl: String
    var bookSourceName: String
    var bookSourceGroup: String?
    var bookSourceType: Int = 0 // 0=小说, 1=音频, 2=漫画, 3=文件
    var bookSourceComment: String?
    var customOrder: Int = 0
    var enabled: Bool = true
    var enabledExplore: Bool = true
    var enabledCookieJar: Bool? = true
    var concurrentRate: String?
    var weight: Int = 0
    var header: String?
    var loginUrl: String?
    var loginUi: String?
    var loginCheckJs: String?
    var coverDecodeJs: String?
    var bookUrlPattern: String?
    var variableComment: String?
    var jsLib: String?
    var searchUrl: String?
    var exploreUrl: String?
    var exploreScreen: String?
    var lastUpdateTime: Int64 = 0
    var respondTime: Int64 = 0
    /// 非空时走内置公开 API 适配器（mangadex / xkcd / wikisource / gutendex / openlibrary）
    var builtinAdapter: String?
    var ruleSearch: LegadoSearchRule?
    var ruleExplore: LegadoExploreRule?
    var ruleBookInfo: LegadoBookInfoRule?
    var ruleToc: LegadoTocRule?
    var ruleContent: LegadoContentRule?

    init(
        bookSourceUrl: String,
        bookSourceName: String,
        bookSourceGroup: String? = nil,
        bookSourceType: Int = 0,
        bookSourceComment: String? = nil,
        customOrder: Int = 0,
        enabled: Bool = true,
        enabledExplore: Bool = true,
        enabledCookieJar: Bool? = true,
        concurrentRate: String? = nil,
        weight: Int = 0,
        header: String? = nil,
        loginUrl: String? = nil,
        loginUi: String? = nil,
        loginCheckJs: String? = nil,
        coverDecodeJs: String? = nil,
        bookUrlPattern: String? = nil,
        variableComment: String? = nil,
        jsLib: String? = nil,
        searchUrl: String? = nil,
        exploreUrl: String? = nil,
        exploreScreen: String? = nil,
        lastUpdateTime: Int64 = 0,
        respondTime: Int64 = 0,
        builtinAdapter: String? = nil,
        ruleSearch: LegadoSearchRule? = nil,
        ruleExplore: LegadoExploreRule? = nil,
        ruleBookInfo: LegadoBookInfoRule? = nil,
        ruleToc: LegadoTocRule? = nil,
        ruleContent: LegadoContentRule? = nil
    ) {
        self.bookSourceUrl = bookSourceUrl
        self.bookSourceName = bookSourceName
        self.bookSourceGroup = bookSourceGroup
        self.bookSourceType = bookSourceType
        self.bookSourceComment = bookSourceComment
        self.customOrder = customOrder
        self.enabled = enabled
        self.enabledExplore = enabledExplore
        self.enabledCookieJar = enabledCookieJar
        self.concurrentRate = concurrentRate
        self.weight = weight
        self.header = header
        self.loginUrl = loginUrl
        self.loginUi = loginUi
        self.loginCheckJs = loginCheckJs
        self.coverDecodeJs = coverDecodeJs
        self.bookUrlPattern = bookUrlPattern
        self.variableComment = variableComment
        self.jsLib = jsLib
        self.searchUrl = searchUrl
        self.exploreUrl = exploreUrl
        self.exploreScreen = exploreScreen
        self.lastUpdateTime = lastUpdateTime
        self.respondTime = respondTime
        self.builtinAdapter = builtinAdapter
        self.ruleSearch = ruleSearch
        self.ruleExplore = ruleExplore
        self.ruleBookInfo = ruleBookInfo
        self.ruleToc = ruleToc
        self.ruleContent = ruleContent
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.bookSourceUrl = (try? c.decode(String.self, forKey: .bookSourceUrl)) ?? ""
        self.bookSourceName = (try? c.decode(String.self, forKey: .bookSourceName)) ?? self.bookSourceUrl
        self.bookSourceGroup = try? c.decodeIfPresent(String.self, forKey: .bookSourceGroup)
        self.bookSourceType = (try? c.decodeIfPresent(Int.self, forKey: .bookSourceType)) ?? 0
        self.bookSourceComment = try? c.decodeIfPresent(String.self, forKey: .bookSourceComment)
        self.customOrder = (try? c.decodeIfPresent(Int.self, forKey: .customOrder)) ?? 0
        self.enabled = (try? c.decodeIfPresent(Bool.self, forKey: .enabled)) ?? true
        self.enabledExplore = (try? c.decodeIfPresent(Bool.self, forKey: .enabledExplore)) ?? true
        self.enabledCookieJar = (try? c.decodeIfPresent(Bool.self, forKey: .enabledCookieJar)) ?? true
        self.concurrentRate = try? c.decodeIfPresent(String.self, forKey: .concurrentRate)
        self.weight = (try? c.decodeIfPresent(Int.self, forKey: .weight)) ?? 0
        self.header = try? c.decodeIfPresent(String.self, forKey: .header)
        self.loginUrl = try? c.decodeIfPresent(String.self, forKey: .loginUrl)
        self.loginUi = try? c.decodeIfPresent(String.self, forKey: .loginUi)
        self.loginCheckJs = try? c.decodeIfPresent(String.self, forKey: .loginCheckJs)
        self.coverDecodeJs = try? c.decodeIfPresent(String.self, forKey: .coverDecodeJs)
        self.bookUrlPattern = try? c.decodeIfPresent(String.self, forKey: .bookUrlPattern)
        self.variableComment = try? c.decodeIfPresent(String.self, forKey: .variableComment)
        self.jsLib = try? c.decodeIfPresent(String.self, forKey: .jsLib)
        self.searchUrl = try? c.decodeIfPresent(String.self, forKey: .searchUrl)
        self.exploreUrl = try? c.decodeIfPresent(String.self, forKey: .exploreUrl)
        self.exploreScreen = try? c.decodeIfPresent(String.self, forKey: .exploreScreen)
        self.lastUpdateTime = (try? c.decodeIfPresent(Int64.self, forKey: .lastUpdateTime)) ?? 0
        self.respondTime = (try? c.decodeIfPresent(Int64.self, forKey: .respondTime)) ?? 0
        self.builtinAdapter = try? c.decodeIfPresent(String.self, forKey: .builtinAdapter)
        self.ruleSearch = try? c.decodeIfPresent(LegadoSearchRule.self, forKey: .ruleSearch)
        self.ruleExplore = try? c.decodeIfPresent(LegadoExploreRule.self, forKey: .ruleExplore)
        self.ruleBookInfo = try? c.decodeIfPresent(LegadoBookInfoRule.self, forKey: .ruleBookInfo)
        self.ruleToc = try? c.decodeIfPresent(LegadoTocRule.self, forKey: .ruleToc)
        self.ruleContent = try? c.decodeIfPresent(LegadoContentRule.self, forKey: .ruleContent)
    }

    var mediaType: MediaType { bookSourceType == 2 ? .comic : .novel }
    var isBuiltinApi: Bool { !(builtinAdapter ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    var displayGroup: String {
        let g = (bookSourceGroup ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return g.isEmpty ? mediaType.label : g
    }
    var groupsList: [String] {
        displayGroup.split(whereSeparator: { ",;，；/ ".contains($0) })
            .map { String($0).trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }
    var supportsExplore: Bool {
        enabledExplore && (isBuiltinApi || !(exploreUrl ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
    }
}

struct ExploreCategory: Identifiable, Hashable {
    var id: String { "\(title)|\(url)" }
    var title: String
    var url: String
    var basisPercent: Double = 0
    var isHeader: Bool = false
}

/// 当第三方书源返回 202/401/403/429/503 或 WAF/人机验证页时抛出的结构化错误
struct SourceVerificationRequiredError: LocalizedError {
    let targetUrl: String
    let sourceName: String
    let statusCode: Int
    let reason: String

    var errorDescription: String? { reason }
}

/// 单源分步调试日志条目（与 Android SourceDebugStep 对齐）
struct SourceDebugStep: Identifiable, Hashable {
    let id = UUID()
    let stage: String
    let success: Bool
    let summary: String
    let detail: String
}

enum SourceHealthState: String, Codable {
    case unknown = "UNKNOWN"
    case checking = "CHECKING"
    case ok = "OK"
    case slow = "SLOW"
    case needsAuth = "NEEDS_AUTH"
    case failed = "FAILED"
}

struct SourceCheckResult: Codable, Hashable {
    var sourceUrl: String
    var state: SourceHealthState
    var latencyMs: Int
    var message: String
    var verifiedToc: Bool = false
    var authUrl: String?
}

// MARK: - 云盘配置模型（夸克 / UC / 阿里 / 115 / 百度）

enum CloudDriveProvider: String, Codable, CaseIterable, Identifiable {
    case quark = "quark"
    case uc = "uc"
    case aliyun = "aliyun"
    case pan115 = "pan115"
    case baidu = "baidu"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .quark: return "夸克网盘"
        case .uc: return "UC 网盘"
        case .aliyun: return "阿里云盘"
        case .pan115: return "115 网盘"
        case .baidu: return "百度网盘"
        }
    }

    var shortName: String {
        switch self {
        case .quark: return "夸克"
        case .uc: return "UC"
        case .aliyun: return "阿里"
        case .pan115: return "115"
        case .baidu: return "百度"
        }
    }

    var webLoginUrl: String {
        switch self {
        case .quark: return "https://pan.quark.cn/list"
        case .uc: return "https://drive.uc.cn/list"
        case .aliyun: return "https://www.alipan.com/drive/home"
        case .pan115: return "https://115.com/?cid=0&offset=0&mode=wangpan"
        case .baidu: return "https://pan.baidu.com/disk/main"
        }
    }

    var domainKeywords: [String] {
        switch self {
        case .quark: return ["quark.cn"]
        case .uc: return ["uc.cn"]
        case .aliyun: return ["alipan.com", "aliyundrive.com"]
        case .pan115: return ["115.com", "115cdn.com"]
        case .baidu: return ["baidu.com"]
        }
    }

    var accentHex: UInt32 {
        switch self {
        case .quark: return 0x2F6FE4
        case .uc: return 0xE57A1F
        case .aliyun: return 0x5B5CE6
        case .pan115: return 0x1E8F6B
        case .baidu: return 0x2563EB
        }
    }

    var systemIcon: String {
        switch self {
        case .quark: return "cloud.fill"
        case .uc: return "externaldrive.connected.to.line.below.fill"
        case .aliyun: return "tray.full.fill"
        case .pan115: return "server.rack"
        case .baidu: return "opticaldiscdrive.fill"
        }
    }

    var supportsQrLogin: Bool {
        switch self {
        case .quark, .aliyun, .pan115: return true
        case .uc, .baidu: return false
        }
    }

    var credentialPlaceholder: String {
        switch self {
        case .quark: return "粘贴夸克 Cookie（需包含 __pus=... 或 __puus=...）"
        case .uc: return "粘贴 UC 网盘 Cookie（需包含 __pus=... 或 __puus=...）"
        case .aliyun: return "粘贴阿里云盘 refresh_token（32位字符）或网页 Cookie"
        case .pan115: return "粘贴 115 Cookie（需包含 UID=...; CID=...; SEID=...）"
        case .baidu: return "粘贴百度网盘 Cookie（需包含 BDUSS=...）"
        }
    }
}

struct CloudDriveCredentialRecord: Codable, Hashable {
    var cookie: String = ""
    var token: String = ""
    var accessToken: String = ""
    var accessTokenExpiry: TimeInterval = 0
    var driveId: String = ""
    var nickname: String = ""
    var vipStatus: String = ""
    var updatedAt: TimeInterval = 0

    var hasValidAuth: Bool {
        !cookie.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            || !token.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}

struct CloudDriveCredentialsStore: Codable {
    var records: [String: CloudDriveCredentialRecord] = [:]

    subscript(provider: CloudDriveProvider) -> CloudDriveCredentialRecord {
        get { records[provider.rawValue] ?? CloudDriveCredentialRecord() }
        set { records[provider.rawValue] = newValue }
    }
}

// MARK: - 影视放映室全协议模型

enum VideoSourceKind: String, Codable {
    case jpysApi = "JPYS_API"
    case appGetApi = "APP_GET_API"
    case appRjApi = "APP_RJ_API"
    case appFoxApi = "APP_FOX_API"
    case appV7Api = "APP_V7_API"
    case app99Api = "APP_99_API"
    case yunDuoApi = "YUN_DUO_API"
    case sp360Api = "SP360_API"
    case panWebShare = "PAN_WEB_SHARE"
    case panSearch = "PAN_SEARCH"
    case personalCloudDrive = "PERSONAL_CLOUD_DRIVE"
    case pushLink = "PUSH_LINK"
    case maccmsJson = "MACCMS_JSON"
    case maccmsXml = "MACCMS_XML"
    case tvboxT4 = "TVBOX_T4"
    case appYsV2 = "APP_YS_V2"
    case dm84Html = "DM84_HTML"
    case anime1Api = "ANIME1_API"
    case genericHtmlVod = "GENERIC_HTML_VOD"
    case xbpqRule = "XBPQ_RULE"
    case tvboxJs = "TVBOX_JS"
    case mangayomiJs = "MANGAYOMI_JS"
    case doubanHot = "DOUBAN_HOT"
    case cloudDriveConfig = "CLOUD_DRIVE_CONFIG"
    case biliApi = "BILI_API"
    case localVideo = "LOCAL_VIDEO"
    case m3uPlaylist = "M3U_PLAYLIST"

    init(from decoder: Decoder) throws {
        let raw = (try? decoder.singleValueContainer().decode(String.self)) ?? ""
        self = VideoSourceKind(rawValue: raw) ?? .maccmsJson
    }

    var badgeLabel: String {
        switch self {
        case .jpysApi: return "秒播"
        case .appGetApi, .appRjApi, .appFoxApi, .appV7Api, .app99Api, .yunDuoApi: return "蓝光"
        case .panWebShare: return "4K网盘"
        case .panSearch: return "盘搜"
        case .personalCloudDrive: return "我的云盘"
        case .pushLink: return "推送"
        case .sp360Api: return "360"
        case .maccmsJson: return "CMS"
        case .maccmsXml: return "XML"
        case .tvboxT4: return "T4"
        case .appYsV2: return "APP"
        case .dm84Html, .anime1Api: return "动漫"
        case .genericHtmlVod: return "影视"
        case .xbpqRule: return "规则"
        case .tvboxJs, .mangayomiJs: return "JS"
        case .doubanHot: return "豆瓣"
        case .cloudDriveConfig: return "配置"
        case .biliApi: return "B站"
        case .localVideo: return "本地"
        case .m3uPlaylist: return "直播"
        }
    }

    var sortPriority: Int {
        switch self {
        case .jpysApi: return 0
        case .panWebShare: return 1
        case .appGetApi, .appRjApi, .appFoxApi, .appV7Api, .app99Api, .yunDuoApi: return 2
        case .maccmsJson, .tvboxT4, .appYsV2, .sp360Api: return 3
        case .genericHtmlVod, .dm84Html, .anime1Api, .xbpqRule, .tvboxJs, .mangayomiJs, .maccmsXml: return 4
        case .panSearch, .pushLink: return 5
        case .cloudDriveConfig, .personalCloudDrive: return 6
        case .doubanHot: return 7
        case .biliApi: return 8
        case .localVideo: return 9
        case .m3uPlaylist: return 10
        }
    }

    var isLive: Bool { self == .m3uPlaylist }
}

enum VideoAspectMode: String, Codable, CaseIterable, Identifiable {
    case fit = "FIT"
    case fill = "FILL"
    case zoom16x9 = "ZOOM_16_9"
    case ratio4x3 = "RATIO_4_3"
    case stretch = "STRETCH"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .fit: return "适应"
        case .fill: return "铺满"
        case .zoom16x9: return "16:9"
        case .ratio4x3: return "4:3"
        case .stretch: return "拉伸"
        }
    }
}

struct VideoCategory: Codable, Identifiable, Hashable {
    var id: String
    var name: String
}

struct VideoRepoRecord: Codable, Identifiable, Hashable {
    var id: String { url }
    var url: String
    var name: String
    var totalCount: Int = 0
    var importedCount: Int = 0
    var lastSyncedAt: TimeInterval = 0
}

struct VideoSource: Codable, Identifiable, Hashable {
    var id: String
    var name: String
    var kind: VideoSourceKind
    var baseUrl: String
    var apiUrl: String
    var enabled: Bool = true
    var repoUrl: String?
    var extSpec: String? = nil
    var userAgent: String? = nil
    var siteKey: String = ""
    var isNsfw: Bool = false
    var searchable: Bool = true
    var notes: String = ""

    init(
        id: String,
        name: String,
        kind: VideoSourceKind,
        baseUrl: String,
        apiUrl: String,
        enabled: Bool = true,
        repoUrl: String? = nil,
        extSpec: String? = nil,
        userAgent: String? = nil,
        siteKey: String = "",
        isNsfw: Bool = false,
        searchable: Bool = true,
        notes: String = ""
    ) {
        self.id = id
        self.name = name
        self.kind = kind
        self.baseUrl = baseUrl
        self.apiUrl = apiUrl
        self.enabled = enabled
        self.repoUrl = repoUrl
        self.extSpec = extSpec
        self.userAgent = userAgent
        self.siteKey = siteKey
        self.isNsfw = isNsfw
        self.searchable = searchable
        self.notes = notes
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.id = (try? c.decode(String.self, forKey: .id)) ?? UUID().uuidString
        self.name = (try? c.decode(String.self, forKey: .name)) ?? "未命名站点"
        self.kind = (try? c.decode(VideoSourceKind.self, forKey: .kind)) ?? .maccmsJson
        self.baseUrl = (try? c.decode(String.self, forKey: .baseUrl)) ?? ""
        self.apiUrl = (try? c.decode(String.self, forKey: .apiUrl)) ?? ""
        self.enabled = (try? c.decodeIfPresent(Bool.self, forKey: .enabled)) ?? true
        self.repoUrl = try? c.decodeIfPresent(String.self, forKey: .repoUrl)
        self.extSpec = try? c.decodeIfPresent(String.self, forKey: .extSpec)
        self.userAgent = try? c.decodeIfPresent(String.self, forKey: .userAgent)
        self.siteKey = (try? c.decodeIfPresent(String.self, forKey: .siteKey)) ?? ""
        self.isNsfw = (try? c.decodeIfPresent(Bool.self, forKey: .isNsfw)) ?? false
        self.searchable = (try? c.decodeIfPresent(Bool.self, forKey: .searchable)) ?? true
        self.notes = (try? c.decodeIfPresent(String.self, forKey: .notes)) ?? ""
    }
}

/// 主流社区精品书源订阅项（清理 404 死链，补全真正可用的漫画源包与全部门户）
struct CuratedBookSubscription: Identifiable, Hashable {
    let id: String
    let name: String
    let maintainer: String
    let category: String
    let mediaScope: String
    let description: String
    let url: String
    let mirrorUrl: String?
    let directJson: Bool
    let estimatedCount: String
    let isBuiltinPack: Bool

    init(
        id: String,
        name: String,
        maintainer: String,
        category: String,
        mediaScope: String,
        description: String,
        url: String,
        mirrorUrl: String?,
        directJson: Bool,
        estimatedCount: String,
        isBuiltinPack: Bool = false
    ) {
        self.id = id
        self.name = name
        self.maintainer = maintainer
        self.category = category
        self.mediaScope = mediaScope
        self.description = description
        self.url = url
        self.mirrorUrl = mirrorUrl
        self.directJson = directJson
        self.estimatedCount = estimatedCount
        self.isBuiltinPack = isBuiltinPack
    }

    static let defaults: [CuratedBookSubscription] = [
        CuratedBookSubscription(
            id: "builtin_comic_open_pack",
            name: "开箱即用漫画与公版文库源包",
            maintainer: "图书馆内置适配器",
            category: "轻小说与漫画",
            mediaScope: "漫画 / 小说",
            description: "含 MangaDex 高清全球漫画、XKCD 经典条漫、中文维基文库与古登堡公版名著，零反爬即点即看，立刻解锁漫画频道。",
            url: "builtin://open_pack",
            mirrorUrl: nil,
            directJson: true,
            estimatedCount: "2 漫画 + 3 名著源",
            isBuiltinPack: true
        ),
        CuratedBookSubscription(
            id: "xiu2_yuedu",
            name: "XIU2 精品书源合集",
            maintainer: "XIU2 / yuedu",
            category: "综合精品",
            mediaScope: "小说",
            description: "社区长期高频维护，每日自动抓取清洗并剔除失效源，支持直链一键覆盖更新。",
            url: "https://fastly.jsdelivr.net/gh/XIU2/yuedu@master/shuyuan",
            mirrorUrl: "https://xiu2.github.io/yuedu/shuyuan",
            directJson: true,
            estimatedCount: "约 20+ 精选清洗源"
        ),
        CuratedBookSubscription(
            id: "liufuyou_yck",
            name: "YCK 源仓库小说整合",
            maintainer: "liufuyou / read",
            category: "综合精品",
            mediaScope: "小说",
            description: "汇聚 YCK 源仓库主流高可用小说源并定期去重校验，内置 jsDelivr 加速镜像。",
            url: "https://cdn.jsdelivr.net/gh/liufuyou/read@main/sources/yck-novel.json",
            mirrorUrl: "https://gh-proxy.com/https://raw.githubusercontent.com/liufuyou/read/main/sources/yck-novel.json",
            directJson: true,
            estimatedCount: "约 260+ 校验源"
        ),
        CuratedBookSubscription(
            id: "liufuyou_yiove",
            name: "Yiove 精品小说整合",
            maintainer: "liufuyou / read",
            category: "综合精品",
            mediaScope: "小说",
            description: "整理自 Yiove 高质量聚合书源仓库，分类清晰，覆盖网文、出版与轻小说。",
            url: "https://cdn.jsdelivr.net/gh/liufuyou/read@main/sources/yiove-novel.json",
            mirrorUrl: "https://gh-proxy.com/https://raw.githubusercontent.com/liufuyou/read/main/sources/yiove-novel.json",
            directJson: true,
            estimatedCount: "约 700+ 校验源"
        ),
        CuratedBookSubscription(
            id: "liufuyou_yck_comic",
            name: "YCK 源仓库漫画合集",
            maintainer: "liufuyou / read",
            category: "轻小说与漫画",
            mediaScope: "漫画",
            description: "汇总社区主流 Legado 图片漫画源（bookSourceType=2），搭配条漫/日漫阅读器使用。",
            url: "https://cdn.jsdelivr.net/gh/liufuyou/read@main/sources/yck-comic.json",
            mirrorUrl: "https://gh-proxy.com/https://raw.githubusercontent.com/liufuyou/read/main/sources/yck-comic.json",
            directJson: true,
            estimatedCount: "社区漫画源"
        ),
        CuratedBookSubscription(
            id: "jiwangyihao_lightnovel",
            name: "吉的轻小说专源",
            maintainer: "jiwangyihao / source-j-legado",
            category: "轻小说与漫画",
            mediaScope: "轻小说",
            description: "专注轻小说（如哔哩轻小说等）深度维护，含加速直链。",
            url: "https://fastly.jsdelivr.net/gh/jiwangyihao/source-j-legado@main/bilinovel.json",
            mirrorUrl: "https://gh-proxy.com/https://raw.githubusercontent.com/jiwangyihao/source-j-legado/main/bilinovel.json",
            directJson: true,
            estimatedCount: "专项维护源"
        ),
        CuratedBookSubscription(
            id: "entr0pia_mixed",
            name: "MyLegadoSource 小说精选集",
            maintainer: "entr0pia",
            category: "轻小说与漫画",
            mediaScope: "小说 / 轻小说",
            description: "开源社区自选归档合集，收录 50+ 精选网文与轻小说书源。",
            url: "https://fastly.jsdelivr.net/gh/entr0pia/MyLegadoSource@master/bookSource.json",
            mirrorUrl: "https://gh-proxy.com/https://raw.githubusercontent.com/entr0pia/MyLegadoSource/master/bookSource.json",
            directJson: true,
            estimatedCount: "50+ 精选源"
        ),
        CuratedBookSubscription(
            id: "fusn126_lk",
            name: "轻之国度 API 专源",
            maintainer: "fusn126 / lk-book-source",
            category: "轻小说与漫画",
            mediaScope: "轻小说",
            description: "适配轻之国度新接口的 Legado 规则源。",
            url: "https://fastly.jsdelivr.net/gh/fusn126/lk-book-source@master/lk-new-api.json",
            mirrorUrl: "https://gh-proxy.com/https://raw.githubusercontent.com/fusn126/lk-book-source/master/lk-new-api.json",
            directJson: true,
            estimatedCount: "专项 API 源"
        ),
        CuratedBookSubscription(
            id: "aoaostar_legado",
            name: "aoaostar 托管精品源",
            maintainer: "aoaostar / legado",
            category: "社区发布页",
            mediaScope: "小说 / 漫画",
            description: "基于主流开源精品源的衍生托管项目，提供稳定同步仓库与分类直链。",
            url: "https://github.com/aoaostar/legado",
            mirrorUrl: nil,
            directJson: false,
            estimatedCount: "GitHub 仓库"
        ),
        CuratedBookSubscription(
            id: "portal_yckceo",
            name: "源仓库（YCK）官方站",
            maintainer: "yckceo.com",
            category: "社区发布页",
            mediaScope: "小说 / 漫画",
            description: "老牌中文书源与漫画源聚合门户，可打开网页按热度检索单源并复制链接导入。",
            url: "https://www.yckceo.com/",
            mirrorUrl: nil,
            directJson: false,
            estimatedCount: "网页直达"
        ),
        CuratedBookSubscription(
            id: "portal_yiove",
            name: "Yiove 书源仓库",
            maintainer: "shuyuan.yiove.com",
            category: "社区发布页",
            mediaScope: "小说 / 漫画",
            description: "高质量中文书源与漫画源共享社区，支持按分类浏览复制 JSON。",
            url: "https://shuyuan.yiove.com/",
            mirrorUrl: nil,
            directJson: false,
            estimatedCount: "网页直达"
        ),
        CuratedBookSubscription(
            id: "portal_miaogongzi",
            name: "喵公子书源管理站",
            maintainer: "miaogongzi",
            category: "社区发布页",
            mediaScope: "小说 / 漫画",
            description: "知名 Legado 懒人书源整合与更新页，提供多档精选包地址复制。",
            url: "http://yuedu.miaogongzi.net/gx.html",
            mirrorUrl: nil,
            directJson: false,
            estimatedCount: "懒人整合"
        )
    ]

    /// 内置开箱即用公开 API 漫画 & 名著源（1:1 复刻 Android 内置适配器）
    static let builtinOpenBookSources: [LegadoBookSource] = [
        LegadoBookSource(
            bookSourceUrl: "https://api.mangadex.org",
            bookSourceName: "MangaDex 全球高清漫画",
            bookSourceGroup: "漫画,官方公开API",
            bookSourceType: 2,
            bookSourceComment: "内置 MangaDex v5 官方开放 API，支持中文/日文/英文高清漫画发现、搜索与多话在线阅读",
            enabled: true,
            enabledExplore: true,
            weight: 100,
            searchUrl: "https://api.mangadex.org/manga?title={{key}}",
            exploreUrl: "热门连载::followedCount\n最近更新::latestUploadedChapter\n高分精品::rating\n新作上架::createdAt",
            builtinAdapter: "mangadex"
        ),
        LegadoBookSource(
            bookSourceUrl: "https://xkcd.com",
            bookSourceName: "XKCD 经典科学条漫",
            bookSourceGroup: "漫画,官方公开API",
            bookSourceType: 2,
            bookSourceComment: "内置 XKCD 官方 JSON API，零反爬高清条漫直连",
            enabled: true,
            enabledExplore: true,
            weight: 80,
            searchUrl: "https://xkcd.com/info.0.json",
            exploreUrl: "最新一期::latest\n经典精选::classic",
            builtinAdapter: "xkcd"
        ),
        LegadoBookSource(
            bookSourceUrl: "https://zh.wikisource.org",
            bookSourceName: "中文维基文库",
            bookSourceGroup: "古籍名著,官方公开API",
            bookSourceType: 0,
            bookSourceComment: "内置中文维基文库官方 MediaWiki API，海量四大名著、史书与公版古典小说直读",
            enabled: true,
            enabledExplore: true,
            weight: 90,
            searchUrl: "https://zh.wikisource.org/w/api.php?action=query&list=search&srsearch={{key}}",
            exploreUrl: "古典名著::古典小说\n武侠志怪::志怪\n诗词文集::诗词",
            builtinAdapter: "wikisource"
        ),
        LegadoBookSource(
            bookSourceUrl: "https://gutendex.com",
            bookSourceName: "古登堡公版名著库",
            bookSourceGroup: "世界名著,官方公开API",
            bookSourceType: 0,
            bookSourceComment: "内置 Project Gutenberg Gutendex 开放 API，支持中英文公版全本在线阅读",
            enabled: true,
            enabledExplore: true,
            weight: 85,
            searchUrl: "https://gutendex.com/books/?search={{key}}",
            exploreUrl: "中文公版::zh\n热门经典::popular\n科幻奇幻::science fiction",
            builtinAdapter: "gutendex"
        )
    ]
}

struct VideoSubtitleTrack: Codable, Identifiable, Hashable {
    var id: String { file }
    var file: String
    var label: String = "字幕"
    var lang: String = ""
}

struct PlayableStream: Identifiable, Hashable {
    var id: String { "\(quality)|\(url.absoluteString)" }
    let url: URL
    let headers: [String: String]
    var quality: String = "默认线路"
    var subtitles: [VideoSubtitleTrack] = []
}

struct VideoEpisode: Codable, Identifiable, Hashable {
    var id: String { "\(index):\(group):\(url)" }
    var index: Int
    var name: String
    var url: String
    var group: String = "主线路"
    var directStreamUrl: String?
    var extraHeaders: [String: String]? = nil
}

struct VideoItem: Codable, Identifiable, Hashable {
    var id: String
    var title: String
    var catalogCode: String
    var link: String
    var posterUrl: String?
    var posterReferer: String? = nil
    var sourceId: String
    var sourceName: String
    var year: String = ""
    var status: String = "正片"
    var qualityHint: String = ""
    var durationHint: String = ""
    var director: String = ""
    var genres: [String] = []
    var description: String = ""
    var totalEpisodes: Int = 0
    var inWatchlist: Bool = false
    var isLocal: Bool = false
    var localFilePath: String?
    var lastEpisodeIndex: Int = 0
    var lastEpisodeTitle: String = ""
    var lastPositionSec: Double = 0
    var lastDurationSec: Double = 0
    var lastWatchedAt: TimeInterval = 0
    /// TVBox 交互与文件夹字段（用于个人网盘目录浏览 / 配置弹窗）
    var action: String = ""
    var vodTag: String = ""
    var styleType: String = ""
    var styleRatio: Double = 0

    var isFolder: Bool { vodTag.lowercased() == "folder" }
    var isAction: Bool { !action.isEmpty || vodTag.lowercased() == "action" }
    var progressFraction: Double {
        guard lastDurationSec > 1 else { return 0 }
        return min(1, max(0, lastPositionSec / lastDurationSec))
    }

    init(
        id: String,
        title: String,
        catalogCode: String,
        link: String,
        posterUrl: String? = nil,
        posterReferer: String? = nil,
        sourceId: String,
        sourceName: String,
        year: String = "",
        status: String = "正片",
        qualityHint: String = "",
        durationHint: String = "",
        director: String = "",
        genres: [String] = [],
        description: String = "",
        totalEpisodes: Int = 0,
        inWatchlist: Bool = false,
        isLocal: Bool = false,
        localFilePath: String? = nil,
        lastEpisodeIndex: Int = 0,
        lastEpisodeTitle: String = "",
        lastPositionSec: Double = 0,
        lastDurationSec: Double = 0,
        lastWatchedAt: TimeInterval = 0,
        action: String = "",
        vodTag: String = "",
        styleType: String = "",
        styleRatio: Double = 0
    ) {
        self.id = id
        self.title = title
        self.catalogCode = catalogCode
        self.link = link
        self.posterUrl = posterUrl
        self.posterReferer = posterReferer
        self.sourceId = sourceId
        self.sourceName = sourceName
        self.year = year
        self.status = status
        self.qualityHint = qualityHint
        self.durationHint = durationHint
        self.director = director
        self.genres = genres
        self.description = description
        self.totalEpisodes = totalEpisodes
        self.inWatchlist = inWatchlist
        self.isLocal = isLocal
        self.localFilePath = localFilePath
        self.lastEpisodeIndex = lastEpisodeIndex
        self.lastEpisodeTitle = lastEpisodeTitle
        self.lastPositionSec = lastPositionSec
        self.lastDurationSec = lastDurationSec
        self.lastWatchedAt = lastWatchedAt
        self.action = action
        self.vodTag = vodTag
        self.styleType = styleType
        self.styleRatio = styleRatio
    }

    /// 容错解码：升级新增字段时永不清空用户原有追番、观影历史和本地视频
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.id = (try? c.decode(String.self, forKey: .id)) ?? UUID().uuidString
        self.title = (try? c.decode(String.self, forKey: .title)) ?? "未命名影片"
        self.catalogCode = (try? c.decodeIfPresent(String.self, forKey: .catalogCode)) ?? "VD-00001"
        self.link = (try? c.decodeIfPresent(String.self, forKey: .link)) ?? ""
        self.posterUrl = try? c.decodeIfPresent(String.self, forKey: .posterUrl)
        self.posterReferer = try? c.decodeIfPresent(String.self, forKey: .posterReferer)
        self.sourceId = (try? c.decodeIfPresent(String.self, forKey: .sourceId)) ?? ""
        self.sourceName = (try? c.decodeIfPresent(String.self, forKey: .sourceName)) ?? ""
        self.year = (try? c.decodeIfPresent(String.self, forKey: .year)) ?? ""
        self.status = (try? c.decodeIfPresent(String.self, forKey: .status)) ?? "正片"
        self.qualityHint = (try? c.decodeIfPresent(String.self, forKey: .qualityHint)) ?? ""
        self.durationHint = (try? c.decodeIfPresent(String.self, forKey: .durationHint)) ?? ""
        self.director = (try? c.decodeIfPresent(String.self, forKey: .director)) ?? ""
        self.genres = (try? c.decodeIfPresent([String].self, forKey: .genres)) ?? []
        self.description = (try? c.decodeIfPresent(String.self, forKey: .description)) ?? ""
        self.totalEpisodes = (try? c.decodeIfPresent(Int.self, forKey: .totalEpisodes)) ?? 0
        self.inWatchlist = (try? c.decodeIfPresent(Bool.self, forKey: .inWatchlist)) ?? false
        self.isLocal = (try? c.decodeIfPresent(Bool.self, forKey: .isLocal)) ?? false
        self.localFilePath = try? c.decodeIfPresent(String.self, forKey: .localFilePath)
        self.lastEpisodeIndex = (try? c.decodeIfPresent(Int.self, forKey: .lastEpisodeIndex)) ?? 0
        self.lastEpisodeTitle = (try? c.decodeIfPresent(String.self, forKey: .lastEpisodeTitle)) ?? ""
        self.lastPositionSec = (try? c.decodeIfPresent(Double.self, forKey: .lastPositionSec)) ?? 0
        self.lastDurationSec = (try? c.decodeIfPresent(Double.self, forKey: .lastDurationSec)) ?? 0
        self.lastWatchedAt = (try? c.decodeIfPresent(TimeInterval.self, forKey: .lastWatchedAt)) ?? 0
        self.action = (try? c.decodeIfPresent(String.self, forKey: .action)) ?? ""
        self.vodTag = (try? c.decodeIfPresent(String.self, forKey: .vodTag)) ?? ""
        self.styleType = (try? c.decodeIfPresent(String.self, forKey: .styleType)) ?? ""
        self.styleRatio = (try? c.decodeIfPresent(Double.self, forKey: .styleRatio)) ?? 0
    }
}

// MARK: - 全局持久化设置

struct ArchiveSettings: Codable {
    var themePreset: ArchiveThemePreset = .paperMono
    var showShelfGridLines: Bool = true
    var novelFontSize: Double = 18.0
    var novelLineSpacing: Double = 10.0
    var novelHorizontalMargin: Double = 20.0
    var novelParagraphSpacing: Double = 14.0
    var novelPagedMode: Bool = false
    var readerPaperTheme: ReaderPaperTheme = .archival
    var comicReadingMode: ComicReadingMode = .verticalStrip
    var ttsSpeechRate: Float = 0.50
    var ttsPitch: Float = 1.0
    var ttsVoiceId: String = ""
    var ttsAutoNextChapter: Bool = true
    var searchConcurrency: Int = 16
    var lastDiscoverChannel: MediaType = .novel
    var lastDiscoverNovelSourceId: String = ""
    var lastDiscoverNovelCategory: String = ""
    var lastDiscoverComicSourceId: String = ""
    var lastDiscoverComicCategory: String = ""
    var lastVideoSourceId: String = ""
    var bookSearchHistory: [String] = []
    var videoSearchHistory: [String] = []
    var videoDefaultSpeed: Float = 1.0
    var videoAutoNextEpisode: Bool = true
    var videoSkipIntroSec: Int = 0
    var videoSkipOutroSec: Int = 0
    var videoCustomUserAgent: String = ""
    var showNsfwVideoSources: Bool = false

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.themePreset = (try? c.decodeIfPresent(ArchiveThemePreset.self, forKey: .themePreset)) ?? .paperMono
        self.showShelfGridLines = (try? c.decodeIfPresent(Bool.self, forKey: .showShelfGridLines)) ?? true
        self.novelFontSize = (try? c.decodeIfPresent(Double.self, forKey: .novelFontSize)) ?? 18.0
        self.novelLineSpacing = (try? c.decodeIfPresent(Double.self, forKey: .novelLineSpacing)) ?? 10.0
        self.novelHorizontalMargin = (try? c.decodeIfPresent(Double.self, forKey: .novelHorizontalMargin)) ?? 20.0
        self.novelParagraphSpacing = (try? c.decodeIfPresent(Double.self, forKey: .novelParagraphSpacing)) ?? 14.0
        self.novelPagedMode = (try? c.decodeIfPresent(Bool.self, forKey: .novelPagedMode)) ?? false
        self.readerPaperTheme = (try? c.decodeIfPresent(ReaderPaperTheme.self, forKey: .readerPaperTheme)) ?? .archival
        self.comicReadingMode = (try? c.decodeIfPresent(ComicReadingMode.self, forKey: .comicReadingMode)) ?? .verticalStrip
        self.ttsSpeechRate = (try? c.decodeIfPresent(Float.self, forKey: .ttsSpeechRate)) ?? 0.50
        self.ttsPitch = (try? c.decodeIfPresent(Float.self, forKey: .ttsPitch)) ?? 1.0
        self.ttsVoiceId = (try? c.decodeIfPresent(String.self, forKey: .ttsVoiceId)) ?? ""
        self.ttsAutoNextChapter = (try? c.decodeIfPresent(Bool.self, forKey: .ttsAutoNextChapter)) ?? true
        self.searchConcurrency = (try? c.decodeIfPresent(Int.self, forKey: .searchConcurrency)) ?? 16
        self.lastDiscoverChannel = (try? c.decodeIfPresent(MediaType.self, forKey: .lastDiscoverChannel)) ?? .novel
        self.lastDiscoverNovelSourceId = (try? c.decodeIfPresent(String.self, forKey: .lastDiscoverNovelSourceId)) ?? ""
        self.lastDiscoverNovelCategory = (try? c.decodeIfPresent(String.self, forKey: .lastDiscoverNovelCategory)) ?? ""
        self.lastDiscoverComicSourceId = (try? c.decodeIfPresent(String.self, forKey: .lastDiscoverComicSourceId)) ?? ""
        self.lastDiscoverComicCategory = (try? c.decodeIfPresent(String.self, forKey: .lastDiscoverComicCategory)) ?? ""
        self.lastVideoSourceId = (try? c.decodeIfPresent(String.self, forKey: .lastVideoSourceId)) ?? ""
        self.bookSearchHistory = (try? c.decodeIfPresent([String].self, forKey: .bookSearchHistory)) ?? []
        self.videoSearchHistory = (try? c.decodeIfPresent([String].self, forKey: .videoSearchHistory)) ?? []
        self.videoDefaultSpeed = (try? c.decodeIfPresent(Float.self, forKey: .videoDefaultSpeed)) ?? 1.0
        self.videoAutoNextEpisode = (try? c.decodeIfPresent(Bool.self, forKey: .videoAutoNextEpisode)) ?? true
        self.videoSkipIntroSec = (try? c.decodeIfPresent(Int.self, forKey: .videoSkipIntroSec)) ?? 0
        self.videoSkipOutroSec = (try? c.decodeIfPresent(Int.self, forKey: .videoSkipOutroSec)) ?? 0
        self.videoCustomUserAgent = (try? c.decodeIfPresent(String.self, forKey: .videoCustomUserAgent)) ?? ""
        self.showNsfwVideoSources = (try? c.decodeIfPresent(Bool.self, forKey: .showNsfwVideoSources)) ?? false
    }
}
