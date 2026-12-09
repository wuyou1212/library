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

// MARK: - 影视放映室模型（苹果 CMS JSON/XML / TVBox T4 / AppYsV2 / XBPQ / B站原生 / 豆瓣热播 / M3U 直播 / 本地视频）

enum VideoSourceKind: String, Codable {
    case maccmsJson = "MACCMS_JSON"
    case maccmsXml = "MACCMS_XML"
    case tvboxT4 = "TVBOX_T4"
    case appYsV2 = "APP_YS_V2"
    case xbpqRule = "XBPQ_RULE"
    case biliApi = "BILI_API"
    case doubanHot = "DOUBAN_HOT"
    case m3uPlaylist = "M3U_PLAYLIST"

    var badgeLabel: String {
        switch self {
        case .maccmsJson: return "CMS"
        case .maccmsXml: return "XML"
        case .tvboxT4: return "T4"
        case .appYsV2: return "APP"
        case .xbpqRule: return "XBPQ"
        case .biliApi: return "B站"
        case .doubanHot: return "豆瓣"
        case .m3uPlaylist: return "直播"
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
