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

enum ReaderPaperTheme: String, Codable, CaseIterable, Identifiable {
    case archival = "ARCHIVAL"
    case linen = "LINEN"
    case sage = "SAGE"
    case ink = "INK"
    case nightBlue = "NIGHT_BLUE"

    var id: String { rawValue }
    var label: String {
        switch self {
        case .archival: return "素白"
        case .linen: return "宣纸"
        case .sage: return "青纸"
        case .ink: return "夜墨"
        case .nightBlue: return "子夜"
        }
    }

    var bgHex: UInt32 {
        switch self {
        case .archival: return 0xF7F6F2
        case .linen: return 0xF3EDE2
        case .sage: return 0xE8EEE7
        case .ink: return 0x151514
        case .nightBlue: return 0x0F141C
        }
    }

    var fgHex: UInt32 {
        switch self {
        case .archival: return 0x181816
        case .linen: return 0x262018
        case .sage: return 0x1B241E
        case .ink: return 0xE6E4DC
        case .nightBlue: return 0xDCE3EE
        }
    }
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
    var sourceId: String
    var sourceName: String
    var bookUrl: String
    var tocUrl: String = ""
    var latestChapter: String = ""
    var wordCount: String = ""
    var inShelf: Bool = false
    var isLocal: Bool = false
    var localFilePath: String?
    var lastChapterIndex: Int = 0
    var lastChapterTitle: String = ""
    var totalChapters: Int = 0
    var lastReadAt: TimeInterval = 0
    var shelfGroup: String = "未分类"
    var addedAt: TimeInterval = 0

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
        sourceId: String,
        sourceName: String,
        bookUrl: String,
        tocUrl: String = "",
        latestChapter: String = "",
        wordCount: String = "",
        inShelf: Bool = false,
        isLocal: Bool = false,
        localFilePath: String? = nil,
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
        self.sourceId = sourceId
        self.sourceName = sourceName
        self.bookUrl = bookUrl
        self.tocUrl = tocUrl
        self.latestChapter = latestChapter
        self.wordCount = wordCount
        self.inShelf = inShelf
        self.isLocal = isLocal
        self.localFilePath = localFilePath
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
        self.sourceId = (try? c.decodeIfPresent(String.self, forKey: .sourceId)) ?? ""
        self.sourceName = (try? c.decodeIfPresent(String.self, forKey: .sourceName)) ?? ""
        self.bookUrl = (try? c.decodeIfPresent(String.self, forKey: .bookUrl)) ?? ""
        self.tocUrl = (try? c.decodeIfPresent(String.self, forKey: .tocUrl)) ?? ""
        self.latestChapter = (try? c.decodeIfPresent(String.self, forKey: .latestChapter)) ?? ""
        self.wordCount = (try? c.decodeIfPresent(String.self, forKey: .wordCount)) ?? ""
        self.inShelf = (try? c.decodeIfPresent(Bool.self, forKey: .inShelf)) ?? false
        self.isLocal = (try? c.decodeIfPresent(Bool.self, forKey: .isLocal)) ?? false
        self.localFilePath = try? c.decodeIfPresent(String.self, forKey: .localFilePath)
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
}

// MARK: - Legado 兼容书源模型（与 Android 端 JSON 字段 100% 互通）

struct LegadoSearchRule: Codable, Hashable {
    var bookList: String?
    var name: String?
    var author: String?
    var bookUrl: String?
    var coverUrl: String?
    var intro: String?
    var kind: String?
    var lastChapter: String?
    var wordCount: String?
    var checkKeyWord: String?
}

struct LegadoExploreRule: Codable, Hashable {
    var bookList: String?
    var name: String?
    var author: String?
    var bookUrl: String?
    var coverUrl: String?
    var intro: String?
    var kind: String?
    var lastChapter: String?
}

struct LegadoBookInfoRule: Codable, Hashable {
    var `init`: String?
    var name: String?
    var author: String?
    var intro: String?
    var coverUrl: String?
    var kind: String?
    var tocUrl: String?
    var lastChapter: String?
    var wordCount: String?
}

struct LegadoTocRule: Codable, Hashable {
    var chapterList: String?
    var chapterName: String?
    var chapterUrl: String?
    var nextTocUrl: String?
}

struct LegadoContentRule: Codable, Hashable {
    var content: String?
    var nextContentUrl: String?
    var replaceRegex: String?
    var imageStyle: String?
}

struct LegadoBookSource: Codable, Identifiable, Hashable {
    var id: String { bookSourceUrl }
    var bookSourceUrl: String
    var bookSourceName: String
    var bookSourceGroup: String?
    var bookSourceType: Int = 0 // 0=小说, 2=漫画
    var bookSourceComment: String?
    var enabled: Bool = true
    var enabledExplore: Bool = true
    var weight: Int = 0
    var header: String?
    var loginUrl: String?
    var searchUrl: String?
    var exploreUrl: String?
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
        enabled: Bool = true,
        enabledExplore: Bool = true,
        weight: Int = 0,
        header: String? = nil,
        loginUrl: String? = nil,
        searchUrl: String? = nil,
        exploreUrl: String? = nil,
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
        self.enabled = enabled
        self.enabledExplore = enabledExplore
        self.weight = weight
        self.header = header
        self.loginUrl = loginUrl
        self.searchUrl = searchUrl
        self.exploreUrl = exploreUrl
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
        self.enabled = (try? c.decodeIfPresent(Bool.self, forKey: .enabled)) ?? true
        self.enabledExplore = (try? c.decodeIfPresent(Bool.self, forKey: .enabledExplore)) ?? true
        self.weight = (try? c.decodeIfPresent(Int.self, forKey: .weight)) ?? 0
        self.header = try? c.decodeIfPresent(String.self, forKey: .header)
        self.loginUrl = try? c.decodeIfPresent(String.self, forKey: .loginUrl)
        self.searchUrl = try? c.decodeIfPresent(String.self, forKey: .searchUrl)
        self.exploreUrl = try? c.decodeIfPresent(String.self, forKey: .exploreUrl)
        self.ruleSearch = try? c.decodeIfPresent(LegadoSearchRule.self, forKey: .ruleSearch)
        self.ruleExplore = try? c.decodeIfPresent(LegadoExploreRule.self, forKey: .ruleExplore)
        self.ruleBookInfo = try? c.decodeIfPresent(LegadoBookInfoRule.self, forKey: .ruleBookInfo)
        self.ruleToc = try? c.decodeIfPresent(LegadoTocRule.self, forKey: .ruleToc)
        self.ruleContent = try? c.decodeIfPresent(LegadoContentRule.self, forKey: .ruleContent)
    }

    var mediaType: MediaType { bookSourceType == 2 ? .comic : .novel }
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
        enabledExplore && !(exploreUrl ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}

struct ExploreCategory: Identifiable, Hashable {
    var id: String { "\(title)|\(url)" }
    var title: String
    var url: String
    var isHeader: Bool = false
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

// MARK: - 影视放映室模型（苹果 CMS JSON/XML / TVBox T4 / 金牌文采秒播 / AppGet·AppQi / AppYsV2 / 巴士动漫 / XBPQ / B站 / 豆瓣 / 云盘配置 / 直播）

enum VideoSourceKind: String, Codable {
    case jpysApi = "JPYS_API"
    case appGetApi = "APP_GET_API"
    case maccmsJson = "MACCMS_JSON"
    case maccmsXml = "MACCMS_XML"
    case tvboxT4 = "TVBOX_T4"
    case appYsV2 = "APP_YS_V2"
    case dm84Html = "DM84_HTML"
    case xbpqRule = "XBPQ_RULE"
    case doubanHot = "DOUBAN_HOT"
    case cloudDriveConfig = "CLOUD_DRIVE_CONFIG"
    case biliApi = "BILI_API"
    case m3uPlaylist = "M3U_PLAYLIST"

    var badgeLabel: String {
        switch self {
        case .jpysApi: return "秒播"
        case .appGetApi: return "蓝光"
        case .maccmsJson: return "CMS"
        case .maccmsXml: return "XML"
        case .tvboxT4: return "T4"
        case .appYsV2: return "APP"
        case .dm84Html: return "动漫"
        case .xbpqRule: return "规则"
        case .doubanHot: return "豆瓣"
        case .cloudDriveConfig: return "云盘"
        case .biliApi: return "B站"
        case .m3uPlaylist: return "直播"
        }
    }

    /// 展示优先级（越小越靠前，确保正经电影/剧集秒播站排在最前面，小学课堂等教育站靠后）
    var sortPriority: Int {
        switch self {
        case .jpysApi: return 0
        case .appGetApi: return 1
        case .maccmsJson, .tvboxT4, .appYsV2: return 2
        case .dm84Html, .xbpqRule, .maccmsXml: return 3
        case .doubanHot: return 4
        case .cloudDriveConfig: return 5
        case .biliApi: return 6
        case .m3uPlaylist: return 7
        }
    }

    var isLive: Bool { self == .m3uPlaylist }
}

struct VideoCategory: Codable, Identifiable, Hashable {
    var id: String
    var name: String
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
        self.notes = (try? c.decodeIfPresent(String.self, forKey: .notes)) ?? ""
    }
}

/// 主流社区精品书源订阅项（与 Android 端 `source_subscriptions.json` 完全对齐）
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

    static let defaults: [CuratedBookSubscription] = [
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
            estimatedCount: "约 120+ 清洗源"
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
            estimatedCount: "约 300+ 校验源"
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
            estimatedCount: "约 200+ 校验源"
        ),
        CuratedBookSubscription(
            id: "shidahuilang_good",
            name: "大灰狼校验精品合集",
            maintainer: "shidahuilang / shuyuan",
            category: "综合精品",
            mediaScope: "小说 / 轻小说",
            description: "国内老牌大型 Legado 书源仓库的精选校验版 good.json，收录面广。",
            url: "https://fastly.jsdelivr.net/gh/shidahuilang/shuyuan@shuyuan/good.json",
            mirrorUrl: "https://gh-proxy.com/https://raw.githubusercontent.com/shidahuilang/shuyuan/shuyuan/good.json",
            directJson: true,
            estimatedCount: "约 500+ 综合源"
        ),
        CuratedBookSubscription(
            id: "jiwangyihao_lightnovel",
            name: "吉的轻小说与漫画专源",
            maintainer: "jiwangyihao / source-j-legado",
            category: "轻小说与漫画",
            mediaScope: "轻小说 / 漫画",
            description: "专注轻小说（如哔哩轻小说等）与衍生漫画源深度维护，含加速直链。",
            url: "https://fastly.jsdelivr.net/gh/jiwangyihao/source-j-legado@main/bilinovel.json",
            mirrorUrl: "https://gh-proxy.com/https://raw.githubusercontent.com/jiwangyihao/source-j-legado/main/bilinovel.json",
            directJson: true,
            estimatedCount: "专项维护源"
        ),
        CuratedBookSubscription(
            id: "entr0pia_mixed",
            name: "MyLegadoSource 小说漫画集",
            maintainer: "entr0pia",
            category: "轻小说与漫画",
            mediaScope: "小说 / 漫画",
            description: "开源社区自选归档合集，同时收录精选小说源与多站点漫画图源。",
            url: "https://fastly.jsdelivr.net/gh/entr0pia/MyLegadoSource@master/bookSource.json",
            mirrorUrl: "https://gh-proxy.com/https://raw.githubusercontent.com/entr0pia/MyLegadoSource/master/bookSource.json",
            directJson: true,
            estimatedCount: "综合 + 漫画源"
        ),
        CuratedBookSubscription(
            id: "fusn126_lk",
            name: "轻之国度 API 小说漫画源",
            maintainer: "fusn126 / lk-book-source",
            category: "轻小说与漫画",
            mediaScope: "轻小说 / 漫画",
            description: "适配轻之国度新接口的 Legado 规则源，同时支持轻小说与漫画条目。",
            url: "https://fastly.jsdelivr.net/gh/fusn126/lk-book-source@master/lk-new-api.json",
            mirrorUrl: "https://gh-proxy.com/https://raw.githubusercontent.com/fusn126/lk-book-source/master/lk-new-api.json",
            directJson: true,
            estimatedCount: "专项 API 源"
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
        )
    ]
}

struct PlayableStream: Hashable {
    let url: URL
    let headers: [String: String]
}

struct VideoEpisode: Codable, Identifiable, Hashable {
    var id: String { "\(index):\(group):\(url)" }
    var index: Int
    var name: String
    var url: String
    var group: String = "主线路"
    var directStreamUrl: String?
}

struct VideoItem: Codable, Identifiable, Hashable {
    var id: String
    var title: String
    var catalogCode: String
    var link: String
    var posterUrl: String?
    var sourceId: String
    var sourceName: String
    var year: String = ""
    var status: String = "正片"
    var director: String = ""
    var genres: [String] = []
    var description: String = ""
    var inWatchlist: Bool = false
    var isLocal: Bool = false
    var localFilePath: String?
    var lastEpisodeIndex: Int = 0
    var lastEpisodeTitle: String = ""
    var lastPositionSec: Double = 0
    var lastWatchedAt: TimeInterval = 0
}

// MARK: - 全局持久化设置

struct ArchiveSettings: Codable {
    var themePreset: ArchiveThemePreset = .paperMono
    var showShelfGridLines: Bool = true
    var novelFontSize: Double = 18.0
    var novelLineSpacing: Double = 10.0
    var readerPaperTheme: ReaderPaperTheme = .archival
    var searchConcurrency: Int = 12
    var lastDiscoverChannel: MediaType = .novel
    var lastDiscoverNovelSourceId: String = ""
    var lastDiscoverNovelCategory: String = ""
    var lastDiscoverComicSourceId: String = ""
    var lastDiscoverComicCategory: String = ""
    var lastVideoSourceId: String = ""
    var bookSearchHistory: [String] = []
    var videoSearchHistory: [String] = []
    var videoDefaultSpeed: Float = 1.0

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.themePreset = (try? c.decodeIfPresent(ArchiveThemePreset.self, forKey: .themePreset)) ?? .paperMono
        self.showShelfGridLines = (try? c.decodeIfPresent(Bool.self, forKey: .showShelfGridLines)) ?? true
        self.novelFontSize = (try? c.decodeIfPresent(Double.self, forKey: .novelFontSize)) ?? 18.0
        self.novelLineSpacing = (try? c.decodeIfPresent(Double.self, forKey: .novelLineSpacing)) ?? 10.0
        self.readerPaperTheme = (try? c.decodeIfPresent(ReaderPaperTheme.self, forKey: .readerPaperTheme)) ?? .archival
        self.searchConcurrency = (try? c.decodeIfPresent(Int.self, forKey: .searchConcurrency)) ?? 12
        self.lastDiscoverChannel = (try? c.decodeIfPresent(MediaType.self, forKey: .lastDiscoverChannel)) ?? .novel
        self.lastDiscoverNovelSourceId = (try? c.decodeIfPresent(String.self, forKey: .lastDiscoverNovelSourceId)) ?? ""
        self.lastDiscoverNovelCategory = (try? c.decodeIfPresent(String.self, forKey: .lastDiscoverNovelCategory)) ?? ""
        self.lastDiscoverComicSourceId = (try? c.decodeIfPresent(String.self, forKey: .lastDiscoverComicSourceId)) ?? ""
        self.lastDiscoverComicCategory = (try? c.decodeIfPresent(String.self, forKey: .lastDiscoverComicCategory)) ?? ""
        self.lastVideoSourceId = (try? c.decodeIfPresent(String.self, forKey: .lastVideoSourceId)) ?? ""
        self.bookSearchHistory = (try? c.decodeIfPresent([String].self, forKey: .bookSearchHistory)) ?? []
        self.videoSearchHistory = (try? c.decodeIfPresent([String].self, forKey: .videoSearchHistory)) ?? []
        self.videoDefaultSpeed = (try? c.decodeIfPresent(Float.self, forKey: .videoDefaultSpeed)) ?? 1.0
    }
}
