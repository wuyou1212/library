import Foundation
import SwiftUI

// MARK: - 独立频道与管理状态模型

struct DiscoverChannelState {
    var sourceId: String = ""
    var sourceName: String = ""
    var categories: [ExploreCategory] = []
    var activeCategoryTitle: String = ""
    var books: [BookItem] = []
    var selectedIndex: Int = 0
    var isLoading: Bool = false
    var error: String? = nil
    var verificationUrl: String? = nil
    var authUrl: String? { verificationUrl }
    var page: Int = 1
    var hasMore: Bool = false
}

enum SourceHealthFilter: String, CaseIterable, Identifiable {
    case all = "全部"
    case readable = "可读"
    case needsAuth = "需验证"
    case failed = "失效"
    case enabled = "已启用"
    case disabled = "已停用"

    var id: String { rawValue }
}

struct WebAuthContext: Identifiable {
    let id = UUID()
    let title: String
    let url: String
    var hint: String? = nil
    var desktopMode: Bool = false
    var customUserAgent: String? = nil
    var sourceUrlForRetry: String? = nil
    var retryTarget: WebAuthRetryTarget = .none
}

/// 图书馆 iOS 满血全局状态中心（v2.1.0 全面对齐 Android + 五大网盘 + TVBox/Mangayomi JS + EPUB/CBZ + 逐段听书）
@MainActor
final class ArchiveViewModel: ObservableObject {
    // 持久化仓库与核心引擎
    let store = ArchiveStore()
    let bookEngine = BookSourceEngine()
    let videoEngine = VideoSourceEngine()

    // MARK: - 全局设置与主题
    @Published var settings: ArchiveSettings
    @Published var toastMessage: String? = nil

    var palette: ArchivePalette { settings.themePreset.palette }
    var isDarkTheme: Bool { settings.themePreset.isDark }

    // MARK: - 书源与健康校验
    @Published var bookSources: [LegadoBookSource] = []
    @Published var sourceHealthMap: [String: SourceCheckResult] = [:]
    @Published var isBatchCheckingSources: Bool = false
    @Published var batchCheckDone: Int = 0
    @Published var batchCheckTotal: Int = 0

    // 书源管理页面持久状态（进入内置网页后返回不丢失）
    @Published var sourceSearchQuery: String = ""
    @Published var sourceMediaFilter: MediaFilter = .all
    @Published var sourceHealthFilter: SourceHealthFilter = .all
    @Published var sourceGroupFilter: String = "全部分组"
    @Published var selectedSourceUrls: Set<String> = []
    @Published var isSourceBatchMode: Bool = false

    // MARK: - 文库：小说与漫画彻底独立双频道
    @Published var discoverChannel: MediaType = .novel
    @Published var discoverViewMode: CatalogViewMode = .grid
    @Published var discoverPlazaMode: Bool = false // false=展架, true=书源广场
    @Published var novelDiscover = DiscoverChannelState()
    @Published var comicDiscover = DiscoverChannelState()
    @Published var exploreCategoryCache: [String: [ExploreCategory]] = [:]

    // MARK: - 书架 / 本地书籍 / 阅读历史
    @Published var shelfBooks: [BookItem] = []
    @Published var localBooks: [BookItem] = []
    @Published var historyBooks: [BookItem] = []
    @Published var isImportingLocalBook: Bool = false
    @Published var shelfGroup: String = "全部藏书"
    @Published var shelfMediaFilter: MediaFilter = .all
    @Published var shelfSortOption: BookSortOption = .recentRead
    @Published var shelfSelectedIndex: Int = 0
    @Published var shelfViewMode: CatalogViewMode = .grid
    @Published var cloudCookieRevision: Int = 0

    // MARK: - 文库搜索（相关度评分 + 同名多源聚合） & 全网换源
    @Published var bookSearchQuery: String = ""
    @Published var bookSearchResults: [BookItem] = []
    @Published var bookSearchMatchMode: SearchMatchMode = .smart
    @Published var bookSearchSortMode: SearchSortMode = .relevance
    @Published var bookSearchMediaFilter: MediaFilter = .all
    @Published var bookSearchOnlyWithCover: Bool = false
    @Published var isSearchingBooks: Bool = false
    @Published var bookSearchChecked: Int = 0
    @Published var bookSearchTotal: Int = 0

    @Published var altSourceBook: BookItem? = nil
    @Published var altSourceResults: [BookItem] = []
    @Published var isSearchingAltSources: Bool = false
    @Published var altSourceChecked: Int = 0
    @Published var altSourceTotal: Int = 0
    @Published var altStrictTitleMatch: Bool = true
    @Published var altSearchByAuthor: Bool = false

    // MARK: - 书籍详情与阅读器状态
    @Published var openedBook: BookItem? = nil
    @Published var openedChapters: [ChapterItem] = []
    @Published var isLoadingBookDetail: Bool = false
    @Published var bookDetailError: String? = nil
    @Published var bookDetailVerifyUrl: String? = nil
    var bookDetailAuthUrl: String? { bookDetailVerifyUrl }

    @Published var activeReaderBook: BookItem? = nil
    @Published var readerChapterIndex: Int = 0
    @Published var readerNovelText: String = ""
    @Published var readerComicPages: [ComicPageItem] = []
    @Published var isLoadingChapter: Bool = false
    @Published var chapterError: String? = nil
    @Published var chapterVerifyUrl: String? = nil
    var chapterAuthUrl: String? { chapterVerifyUrl }

    // 本地 TXT / EPUB / CBZ 章节缓存
    private var localContentCache: [String: LocalBookImporter.LocalParsedContent] = [:]

    // MARK: - 影视放映室状态（全协议点播 + 个人云盘目录栈 + 直播 + 仓库记录）
    @Published var videoSources: [VideoSource] = []
    @Published var videoRepos: [VideoRepoRecord] = []
    @Published var lastMultiRepoCandidates: [(name: String, url: String)] = []
    @Published var activeVideoSourceId: String = ""
    @Published var videoCategories: [VideoCategory] = []
    @Published var activeVideoCategoryId: String = ""
    @Published var videoFolderStack: [(id: String, title: String)] = []
    @Published var videoFeed: [VideoItem] = []
    @Published var isLoadingVideos: Bool = false
    @Published var videoError: String? = nil
    @Published var videoPage: Int = 1
    @Published var videoHasMore: Bool = false

    @Published var activeLiveSourceId: String = ""
    @Published var liveCategories: [VideoCategory] = []
    @Published var activeLiveCategoryId: String = ""
    @Published var liveFeed: [VideoItem] = []
    @Published var isLoadingLive: Bool = false
    @Published var liveError: String? = nil

    @Published var videoWatchlist: [VideoItem] = []
    @Published var videoHistory: [VideoItem] = []
    @Published var localVideos: [VideoItem] = []

    @Published var videoSearchQuery: String = ""
    @Published var videoSearchResults: [VideoItem] = []
    @Published var isSearchingVideos: Bool = false
    @Published var videoSearchChecked: Int = 0
    @Published var videoSearchTotal: Int = 0

    // MARK: - 内置网页认证弹窗（WKWebView + 双向 Cookie 自动同步）
    @Published var activeWebAuth: WebAuthContext? = nil

    // 异步任务句柄
    private var novelDiscoverTask: Task<Void, Never>?
    private var comicDiscoverTask: Task<Void, Never>?
    private var bookSearchTask: Task<Void, Never>?
    private var altSearchTask: Task<Void, Never>?
    private var batchCheckTask: Task<Void, Never>?
    private var videoFeedTask: Task<Void, Never>?
    private var liveFeedTask: Task<Void, Never>?
    private var videoSearchTask: Task<Void, Never>?
    private var toastTask: Task<Void, Never>?

    init() {
        CloudDriveService.shared.attachStore(store)
        let loadedSettings = store.loadSettings()
        self.settings = loadedSettings
        self.discoverChannel = loadedSettings.lastDiscoverChannel
        self.bookSources = store.loadBookSources()
        self.shelfBooks = store.loadShelfBooks()
        self.localBooks = store.loadLocalBooks()
        self.historyBooks = store.loadHistoryBooks()
        self.videoSources = Self.sortVideoSources(store.loadVideoSources())
        self.videoRepos = store.loadVideoRepos()
        self.videoWatchlist = store.loadVideoWatchlist()
        self.videoHistory = store.loadVideoHistory()
        self.localVideos = store.loadLocalVideos()

        // 恢复上次选择的影视点播站点与直播站点（优先正经影视点播源）
        if !loadedSettings.lastVideoSourceId.isEmpty,
           videoSources.contains(where: { $0.id == loadedSettings.lastVideoSourceId && $0.enabled && !$0.kind.isLive }) {
            self.activeVideoSourceId = loadedSettings.lastVideoSourceId
        } else if let firstVod = videoSources.first(where: { $0.enabled && !$0.kind.isLive && $0.kind != .cloudDriveConfig && $0.kind != .pushLink }) {
            self.activeVideoSourceId = firstVod.id
        } else if let firstAny = videoSources.first(where: { $0.enabled && !$0.kind.isLive }) {
            self.activeVideoSourceId = firstAny.id
        } else if let firstAny = videoSources.first(where: { $0.enabled }) {
            self.activeVideoSourceId = firstAny.id
        }
        if let firstLive = videoSources.first(where: { $0.enabled && $0.kind.isLive }) {
            self.activeLiveSourceId = firstLive.id
        }

        // 启动时静默恢复当前频道文库与当前片源片库
        bootstrapChannelIfNeeded(.novel)
        bootstrapChannelIfNeeded(.comic)
        if !activeVideoSourceId.isEmpty { loadVideoFeed(reset: true) }
        if !activeLiveSourceId.isEmpty { loadLiveFeed() }
    }

    // MARK: - 轻提示

    func showToast(_ message: String) {
        toastTask?.cancel()
        withAnimation(.easeOut(duration: 0.2)) {
            toastMessage = message
        }
        toastTask = Task {
            try? await Task.sleep(nanoseconds: 2_600_000_000)
            guard !Task.isCancelled else { return }
            withAnimation(.easeIn(duration: 0.25)) {
                toastMessage = nil
            }
        }
    }

    // MARK: - 设置与主题

    func updateThemePreset(_ preset: ArchiveThemePreset) {
        settings.themePreset = preset
        store.saveSettings(settings)
    }

    func toggleQuickDarkTheme() {
        let next: ArchiveThemePreset = settings.themePreset.isDark ? .paperMono : .charcoalInk
        updateThemePreset(next)
    }

    func updateSearchConcurrency(_ count: Int) {
        settings.searchConcurrency = max(4, min(24, count))
        store.saveSettings(settings)
    }

    func toggleShelfGridLines() {
        settings.showShelfGridLines.toggle()
        store.saveSettings(settings)
    }

    func selectDiscoverIndex(_ index: Int, for media: MediaType? = nil) {
        let ch = media ?? discoverChannel
        updateChannelState(ch) { state in
            let maxIdx = max(0, state.books.count - 1)
            state.selectedIndex = max(0, min(maxIdx, index))
        }
    }

    func updateReaderPaperTheme(_ theme: ReaderPaperTheme) {
        settings.readerPaperTheme = theme
        store.saveSettings(settings)
    }

    func updateNovelFontSize(_ size: Double) {
        settings.novelFontSize = min(30, max(13, size))
        store.saveSettings(settings)
    }

    func updateNovelLineSpacing(_ spacing: Double) {
        settings.novelLineSpacing = min(24, max(4, spacing))
        store.saveSettings(settings)
    }

    func updateNovelHorizontalMargin(_ margin: Double) {
        settings.novelHorizontalMargin = min(38, max(10, margin))
        store.saveSettings(settings)
    }

    func updateNovelParagraphSpacing(_ spacing: Double) {
        settings.novelParagraphSpacing = min(28, max(4, spacing))
        store.saveSettings(settings)
    }

    func updateNovelPagedMode(_ paged: Bool) {
        settings.novelPagedMode = paged
        store.saveSettings(settings)
    }

    func updateComicReadingMode(_ mode: ComicReadingMode) {
        settings.comicReadingMode = mode
        store.saveSettings(settings)
    }

    func updateTtsSettings(rate: Float? = nil, pitch: Float? = nil, voiceId: String? = nil, autoNext: Bool? = nil) {
        if let r = rate { settings.ttsSpeechRate = min(0.70, max(0.32, r)) }
        if let p = pitch { settings.ttsPitch = min(1.5, max(0.7, p)) }
        if let v = voiceId { settings.ttsVoiceId = v }
        if let a = autoNext { settings.ttsAutoNextChapter = a }
        store.saveSettings(settings)
    }

    func updateVideoPreferences(
        defaultSpeed: Float? = nil,
        autoNext: Bool? = nil,
        skipIntroSec: Int? = nil,
        skipOutroSec: Int? = nil,
        customUserAgent: String? = nil,
        showNsfw: Bool? = nil
    ) {
        if let s = defaultSpeed { settings.videoDefaultSpeed = s }
        if let a = autoNext { settings.videoAutoNextEpisode = a }
        if let si = skipIntroSec { settings.videoSkipIntroSec = max(0, min(300, si)) }
        if let so = skipOutroSec { settings.videoSkipOutroSec = max(0, min(300, so)) }
        if let ua = customUserAgent { settings.videoCustomUserAgent = ua }
        if let nsfw = showNsfw { settings.showNsfwVideoSources = nsfw }
        store.saveSettings(settings)
    }

    /// 将相对路径或绝对路径统一解析为当前沙箱可读取路径（供本地封面 / 本地漫画 / 本地视频使用）
    func resolveLocalPath(_ raw: String?, fallbackSubfolder: String? = nil) -> String? {
        store.resolveStoredPath(raw, fallbackSubfolder: fallbackSubfolder)?.path
    }

    // MARK: - 文库双频道管理（小说与漫画彻底互不干涉）

    var activeDiscoverState: DiscoverChannelState {
        discoverChannel == .novel ? novelDiscover : comicDiscover
    }

    func exploreSources(for media: MediaType) -> [LegadoBookSource] {
        bookSources.filter { $0.enabled && $0.supportsExplore && $0.mediaType == media }
    }

    func selectDiscoverChannel(_ media: MediaType) {
        discoverChannel = media
        settings.lastDiscoverChannel = media
        store.saveSettings(settings)
        let st = media == .novel ? novelDiscover : comicDiscover
        if st.books.isEmpty && !st.isLoading {
            bootstrapChannelIfNeeded(media)
        }
    }

    func bootstrapChannelIfNeeded(_ media: MediaType) {
        let candidates = exploreSources(for: media)
        guard !candidates.isEmpty else {
            updateChannelState(media) { state in
                state = DiscoverChannelState()
            }
            return
        }
        let savedSourceId = media == .novel ? settings.lastDiscoverNovelSourceId : settings.lastDiscoverComicSourceId
        let savedCat = media == .novel ? settings.lastDiscoverNovelCategory : settings.lastDiscoverComicCategory
        let chosen = candidates.first(where: { $0.bookSourceUrl == savedSourceId }) ?? candidates[0]
        selectDiscoverSource(chosen, preferredCategoryTitle: savedCat, mediaOverride: media)
    }

    func selectDiscoverSource(_ source: LegadoBookSource, preferredCategoryTitle: String? = nil, mediaOverride: MediaType? = nil) {
        let media = mediaOverride ?? source.mediaType
        let cats = bookEngine.parseExploreCategories(source)
        let selectable = cats.filter { !$0.isHeader && !$0.url.isEmpty }
        let targetCat = selectable.first(where: { $0.title == preferredCategoryTitle }) ?? selectable.first

        if media == .novel {
            settings.lastDiscoverNovelSourceId = source.bookSourceUrl
            settings.lastDiscoverNovelCategory = targetCat?.title ?? ""
        } else {
            settings.lastDiscoverComicSourceId = source.bookSourceUrl
            settings.lastDiscoverComicCategory = targetCat?.title ?? ""
        }
        store.saveSettings(settings)

        updateChannelState(media) { state in
            state.sourceId = source.bookSourceUrl
            state.sourceName = source.bookSourceName
            state.categories = cats
            state.activeCategoryTitle = targetCat?.title ?? ""
            state.books = []
            state.selectedIndex = 0
            state.error = nil
            state.verificationUrl = nil
            state.page = 1
            state.hasMore = false
        }

        if let cat = targetCat {
            loadDiscoverCategory(cat, for: media, source: source, page: 1)
        }
    }

    func selectDiscoverCategory(_ category: ExploreCategory, for media: MediaType? = nil) {
        let ch = media ?? discoverChannel
        let st = ch == .novel ? novelDiscover : comicDiscover
        guard let source = bookSources.first(where: { $0.bookSourceUrl == st.sourceId }) else { return }

        if ch == .novel {
            settings.lastDiscoverNovelCategory = category.title
        } else {
            settings.lastDiscoverComicCategory = category.title
        }
        store.saveSettings(settings)

        loadDiscoverCategory(category, for: ch, source: source, page: 1)
    }

    func refreshActiveDiscover(for media: MediaType? = nil) {
        let ch = media ?? discoverChannel
        let st = ch == .novel ? novelDiscover : comicDiscover
        guard let source = bookSources.first(where: { $0.bookSourceUrl == st.sourceId }) else {
            bootstrapChannelIfNeeded(ch)
            return
        }
        if let cat = st.categories.first(where: { $0.title == st.activeCategoryTitle && !$0.url.isEmpty })
            ?? st.categories.first(where: { !$0.isHeader && !$0.url.isEmpty }) {
            loadDiscoverCategory(cat, for: ch, source: source, page: 1)
        }
    }

    func loadMoreActiveDiscover() {
        let ch = discoverChannel
        let st = ch == .novel ? novelDiscover : comicDiscover
        guard !st.isLoading, st.hasMore,
              let source = bookSources.first(where: { $0.bookSourceUrl == st.sourceId }),
              let cat = st.categories.first(where: { $0.title == st.activeCategoryTitle && !$0.url.isEmpty }) else {
            return
        }
        loadDiscoverCategory(cat, for: ch, source: source, page: st.page + 1)
    }

    private func loadDiscoverCategory(_ category: ExploreCategory, for media: MediaType, source: LegadoBookSource, page: Int) {
        let taskRef = media == .novel ? novelDiscoverTask : comicDiscoverTask
        taskRef?.cancel()

        updateChannelState(media) { state in
            state.activeCategoryTitle = category.title
            state.isLoading = true
            state.error = nil
            state.verificationUrl = nil
            if page == 1 { state.books = [] }
        }

        let newTask = Task { [weak self] in
            guard let self else { return }
            do {
                let fetched = try await bookEngine.fetchExploreBooks(source: source, category: category, page: page)
                guard !Task.isCancelled else { return }
                let shelfIds = Set(self.shelfBooks.map(\.id))
                let enriched = fetched.map { item -> BookItem in
                    var b = item
                    b.inShelf = shelfIds.contains(item.id)
                    return b
                }
                self.updateChannelState(media) { state in
                    if page == 1 {
                        state.books = enriched
                        state.selectedIndex = 0
                    } else {
                        let existing = Set(state.books.map(\.id))
                        state.books.append(contentsOf: enriched.filter { !existing.contains($0.id) })
                    }
                    state.page = page
                    state.hasMore = !enriched.isEmpty && (source.isBuiltinApi || category.url.contains("{{page"))
                    state.isLoading = false
                    if state.books.isEmpty {
                        state.error = "该分类暂未解析到书目，可尝试切换分类或在书源管理中通过网页验证。"
                        state.verificationUrl = source.loginUrl ?? source.bookSourceUrl
                    }
                }
            } catch let verifyErr as SourceVerificationRequiredError {
                guard !Task.isCancelled else { return }
                self.updateChannelState(media) { state in
                    state.isLoading = false
                    state.error = verifyErr.reason
                    state.verificationUrl = verifyErr.targetUrl
                }
            } catch {
                guard !Task.isCancelled else { return }
                self.updateChannelState(media) { state in
                    state.isLoading = false
                    state.error = error.localizedDescription
                }
            }
        }
        if media == .novel {
            novelDiscoverTask = newTask
        } else {
            comicDiscoverTask = newTask
        }
    }

    private func updateChannelState(_ media: MediaType, mutate: (inout DiscoverChannelState) -> Void) {
        if media == .novel {
            mutate(&novelDiscover)
        } else {
            mutate(&comicDiscover)
        }
    }

    // MARK: - 书源导入、启停、删除、单源调试与深度校验

    func importBookSources(fromText raw: String) {
        let parsed = BookSourceEngine.parseLegadoSourcesJson(raw)
        guard !parsed.isEmpty else {
            showToast("未识别到有效的 Legado JSON 书源")
            return
        }
        mergeImportedBookSources(parsed)
    }

    func importBookSources(fromUrl urlString: String) async {
        let trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        do {
            let (raw, _) = try await bookEngine.fetchRawText(from: trimmed)
            let parsed = BookSourceEngine.parseLegadoSourcesJson(raw)
            if parsed.isEmpty {
                showToast("链接返回内容未包含可解析的书源")
            } else {
                mergeImportedBookSources(parsed)
            }
        } catch {
            showToast("导入失败：\(error.localizedDescription)")
        }
    }

    func importCuratedSubscription(_ sub: CuratedBookSubscription) async {
        if sub.isBuiltinPack {
            mergeImportedBookSources(CuratedBookSubscription.builtinOpenBookSources)
            return
        }
        let urls = [sub.url, sub.mirrorUrl].compactMap { $0 }.filter { !$0.isEmpty }
        var lastErr: Error?
        for u in urls {
            do {
                let (raw, _) = try await bookEngine.fetchRawText(from: u)
                let parsed = BookSourceEngine.parseLegadoSourcesJson(raw)
                if !parsed.isEmpty {
                    mergeImportedBookSources(parsed)
                    return
                }
            } catch {
                lastErr = error
            }
        }
        showToast("订阅「\(sub.name)」失败：\(lastErr?.localizedDescription ?? "未解析到书源")")
    }

    func importBookSources(fromFileUrl url: URL) {
        let granted = url.startAccessingSecurityScopedResource()
        defer { if granted { url.stopAccessingSecurityScopedResource() } }
        guard let data = try? Data(contentsOf: url),
              let text = String(data: data, encoding: .utf8) ?? String(data: data, encoding: .unicode) else {
            showToast("无法读取所选书源文件")
            return
        }
        importBookSources(fromText: text)
    }

    private func mergeImportedBookSources(_ incoming: [LegadoBookSource]) {
        var existingByUrl = Dictionary(uniqueKeysWithValues: bookSources.map { ($0.bookSourceUrl, $0) })
        var added = 0
        var updated = 0
        for src in incoming {
            if existingByUrl[src.bookSourceUrl] != nil {
                updated += 1
            } else {
                added += 1
            }
            existingByUrl[src.bookSourceUrl] = src
        }
        bookSources = Array(existingByUrl.values).sorted {
            if $0.enabled != $1.enabled { return $0.enabled && !$1.enabled }
            if $0.weight != $1.weight { return $0.weight > $1.weight }
            return $0.bookSourceName.localizedCompare($1.bookSourceName) == .orderedAscending
        }
        store.saveBookSources(bookSources)
        showToast("已导入书源：新增 \(added) 个，更新 \(updated) 个")
        if novelDiscover.sourceId.isEmpty { bootstrapChannelIfNeeded(.novel) }
        if comicDiscover.sourceId.isEmpty { bootstrapChannelIfNeeded(.comic) }
    }

    func debugSource(_ source: LegadoBookSource, keyword: String) async -> [SourceDebugStep] {
        await bookEngine.debugSource(source, keyword: keyword)
    }

    func debugBookSource(_ source: LegadoBookSource, keyword: String) async -> [SourceDebugStep] {
        await debugSource(source, keyword: keyword)
    }

    func createBlankBookSource(mediaType: MediaType = .novel) -> LegadoBookSource {
        LegadoBookSource(
            bookSourceUrl: "https://example.com",
            bookSourceName: "新建书源",
            bookSourceGroup: mediaType == .comic ? "漫画" : "自定义",
            bookSourceType: mediaType == .comic ? 2 : 0,
            enabled: true,
            enabledExplore: true
        )
    }

    func batchSetBookSourcesEnabled(_ urls: Set<String>, enabled: Bool) {
        guard !urls.isEmpty else { return }
        var count = 0
        for idx in bookSources.indices where urls.contains(bookSources[idx].bookSourceUrl) {
            if bookSources[idx].enabled != enabled {
                bookSources[idx].enabled = enabled
                count += 1
            }
        }
        store.saveBookSources(bookSources)
        syncDiscoverAfterSourceMutation(affectedUrls: urls)
        showToast(enabled ? "已批量启用 \(count) 个书源" : "已批量停用 \(count) 个书源")
    }

    func cachedExploreCategories(for source: LegadoBookSource) -> [ExploreCategory] {
        if let cached = exploreCategoryCache[source.bookSourceUrl] {
            return cached
        }
        let raw = (source.exploreUrl ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if !raw.hasPrefix("@js:") && !raw.contains("<js>") {
            return bookEngine.parseExploreCategories(source)
        }
        return []
    }

    func preloadExploreCategories(for sources: [LegadoBookSource]) {
        let missing = sources.filter { exploreCategoryCache[$0.bookSourceUrl] == nil }
        guard !missing.isEmpty else { return }
        let engine = bookEngine
        Task { [weak self] in
            let computed: [(String, [ExploreCategory])] = await Task.detached(priority: .utility) {
                missing.map { ($0.bookSourceUrl, engine.parseExploreCategories($0)) }
            }.value
            guard let self else { return }
            for (u, cats) in computed {
                self.exploreCategoryCache[u] = cats
            }
        }
    }

    func toggleBookSourceEnabled(_ sourceUrl: String) {
        guard let idx = bookSources.firstIndex(where: { $0.bookSourceUrl == sourceUrl }) else { return }
        bookSources[idx].enabled.toggle()
        store.saveBookSources(bookSources)
        syncDiscoverAfterSourceMutation(affectedUrls: [sourceUrl])
    }

    func deleteBookSource(_ sourceUrl: String) {
        let name = bookSources.first(where: { $0.bookSourceUrl == sourceUrl })?.bookSourceName ?? "书源"
        bookSources.removeAll { $0.bookSourceUrl == sourceUrl }
        sourceHealthMap.removeValue(forKey: sourceUrl)
        selectedSourceUrls.remove(sourceUrl)
        store.saveBookSources(bookSources)
        syncDiscoverAfterSourceMutation(affectedUrls: [sourceUrl])
        showToast("已删除书源「\(name)」")
    }

    func deleteBookSources(_ urls: Set<String>) {
        guard !urls.isEmpty else { return }
        let before = bookSources.count
        bookSources.removeAll { urls.contains($0.bookSourceUrl) }
        for u in urls {
            sourceHealthMap.removeValue(forKey: u)
            selectedSourceUrls.remove(u)
        }
        let removed = before - bookSources.count
        store.saveBookSources(bookSources)
        syncDiscoverAfterSourceMutation(affectedUrls: urls)
        showToast("已删除 \(removed) 个书源")
    }

    func deleteFailedBookSources() {
        let failedUrls = Set(
            bookSources.filter { sourceHealthMap[$0.bookSourceUrl]?.state == .failed }
                .map(\.bookSourceUrl)
        )
        if failedUrls.isEmpty {
            showToast("当前没有标记为失效的书源")
            return
        }
        deleteBookSources(failedUrls)
    }

    func disableUnreadableBookSources() {
        var count = 0
        for idx in bookSources.indices {
            let st = sourceHealthMap[bookSources[idx].bookSourceUrl]?.state
            if st == .failed && bookSources[idx].enabled {
                bookSources[idx].enabled = false
                count += 1
            }
        }
        store.saveBookSources(bookSources)
        showToast(count > 0 ? "已停用 \(count) 个失效书源" : "没有需要停用的失效书源")
    }

    private func syncDiscoverAfterSourceMutation(affectedUrls: Set<String>) {
        if affectedUrls.contains(novelDiscover.sourceId) {
            if bookSources.first(where: { $0.bookSourceUrl == novelDiscover.sourceId && $0.enabled }) == nil {
                bootstrapChannelIfNeeded(.novel)
            }
        }
        if affectedUrls.contains(comicDiscover.sourceId) {
            if bookSources.first(where: { $0.bookSourceUrl == comicDiscover.sourceId && $0.enabled }) == nil {
                bootstrapChannelIfNeeded(.comic)
            }
        }
    }

    func checkSingleSource(_ source: LegadoBookSource) {
        sourceHealthMap[source.bookSourceUrl] = SourceCheckResult(
            sourceUrl: source.bookSourceUrl,
            state: .checking,
            latencyMs: 0,
            message: "测速中..."
        )
        Task { [weak self] in
            guard let self else { return }
            let result = await bookEngine.checkSource(source)
            self.sourceHealthMap[source.bookSourceUrl] = result
            self.showToast("「\(source.bookSourceName)」：\(result.message)")
        }
    }

    func checkSourceByUrl(_ sourceUrl: String) {
        guard let src = bookSources.first(where: { $0.bookSourceUrl == sourceUrl }) else { return }
        checkSingleSource(src)
    }

    func startBatchCheckSources(_ targets: [LegadoBookSource]) {
        batchCheckTask?.cancel()
        guard !targets.isEmpty else {
            showToast("没有待校验的书源")
            return
        }
        isBatchCheckingSources = true
        batchCheckDone = 0
        batchCheckTotal = targets.count

        batchCheckTask = Task { [weak self] in
            guard let self else { return }
            let maxConcurrent = 6
            await withTaskGroup(of: SourceCheckResult.self) { group in
                var index = 0
                while index < min(maxConcurrent, targets.count) {
                    let src = targets[index]
                    self.sourceHealthMap[src.bookSourceUrl] = SourceCheckResult(
                        sourceUrl: src.bookSourceUrl,
                        state: .checking,
                        latencyMs: 0,
                        message: "检测中..."
                    )
                    group.addTask { await self.bookEngine.checkSource(src) }
                    index += 1
                }
                while let result = await group.next() {
                    if Task.isCancelled { break }
                    self.sourceHealthMap[result.sourceUrl] = result
                    self.batchCheckDone += 1
                    if index < targets.count {
                        let nextSrc = targets[index]
                        self.sourceHealthMap[nextSrc.bookSourceUrl] = SourceCheckResult(
                            sourceUrl: nextSrc.bookSourceUrl,
                            state: .checking,
                            latencyMs: 0,
                            message: "检测中..."
                        )
                        group.addTask { await self.bookEngine.checkSource(nextSrc) }
                        index += 1
                    }
                }
            }
            self.isBatchCheckingSources = false
            self.showToast("已完成 \(self.batchCheckDone) 个书源深度校验")
        }
    }

    func stopBatchCheckSources() {
        batchCheckTask?.cancel()
        isBatchCheckingSources = false
    }

    var availableSourceGroups: [String] {
        var set = Set<String>()
        for src in bookSources {
            for g in src.groupsList { set.insert(g) }
        }
        return ["全部分组"] + set.sorted()
    }

    var filteredBookSources: [LegadoBookSource] {
        let q = sourceSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        return bookSources.filter { src in
            if sourceMediaFilter == .novel && src.mediaType != .novel { return false }
            if sourceMediaFilter == .comic && src.mediaType != .comic { return false }
            if sourceGroupFilter != "全部分组" && !src.groupsList.contains(sourceGroupFilter) { return false }
            if !q.isEmpty {
                let hay = "\(src.bookSourceName) \(src.bookSourceUrl) \(src.displayGroup)"
                if !hay.localizedCaseInsensitiveContains(q) { return false }
            }
            let health = sourceHealthMap[src.bookSourceUrl]
            switch sourceHealthFilter {
            case .all: return true
            case .readable:
                return health?.state == .ok || health?.state == .slow || health?.verifiedToc == true
            case .needsAuth:
                return health?.state == .needsAuth
            case .failed:
                return health?.state == .failed
            case .enabled:
                return src.enabled
            case .disabled:
                return !src.enabled
            }
        }
    }

    // MARK: - 书架、全格式本地书籍（TXT / EPUB / CBZ）与阅读历史

    func isBookInShelf(_ book: BookItem) -> Bool {
        shelfBooks.contains { $0.id == book.id }
    }

    func toggleShelf(_ book: BookItem) {
        var updated = book
        if let idx = shelfBooks.firstIndex(where: { $0.id == book.id }) {
            shelfBooks.remove(at: idx)
            updated.inShelf = false
            showToast("已移出书架")
        } else {
            updated.inShelf = true
            let now = Date().timeIntervalSince1970
            updated.addedAt = now
            updated.lastReadAt = now
            shelfBooks.insert(updated, at: 0)
            showToast("已加入书架")
        }
        store.saveShelfBooks(shelfBooks)
        syncInShelfFlag(bookId: book.id, inShelf: updated.inShelf)
    }

    private func syncInShelfFlag(bookId: String, inShelf: Bool) {
        if let idx = novelDiscover.books.firstIndex(where: { $0.id == bookId }) {
            novelDiscover.books[idx].inShelf = inShelf
        }
        if let idx = comicDiscover.books.firstIndex(where: { $0.id == bookId }) {
            comicDiscover.books[idx].inShelf = inShelf
        }
        if openedBook?.id == bookId {
            openedBook?.inShelf = inShelf
        }
    }

    func importLocalBookFile(from url: URL) {
        isImportingLocalBook = true
        Task { [weak self] in
            guard let self else { return }
            do {
                let (book, parsed) = try await LocalBookImporter.importFile(from: url, store: self.store)
                self.localContentCache[book.id] = parsed
                self.localBooks.removeAll { $0.id == book.id }
                self.localBooks.insert(book, at: 0)
                self.store.saveLocalBooks(self.localBooks)
                if !self.shelfBooks.contains(where: { $0.id == book.id }) {
                    self.shelfBooks.insert(book, at: 0)
                    self.store.saveShelfBooks(self.shelfBooks)
                }
                self.isImportingLocalBook = false
                self.showToast("已导入本地 \(book.displayLocalFormat)《\(book.title)》（\(book.totalChapters) 章）")
            } catch {
                self.isImportingLocalBook = false
                self.showToast("导入本地文档失败：\(error.localizedDescription)")
            }
        }
    }

    func deleteLocalBook(_ book: BookItem) {
        localBooks.removeAll { $0.id == book.id }
        shelfBooks.removeAll { $0.id == book.id }
        store.removeStoredFile(relativeOrAbsolutePath: book.localFilePath, fallbackSubfolder: "LocalBooks")
        if let cPath = book.coverFilePath {
            store.removeStoredFile(relativeOrAbsolutePath: cPath, fallbackSubfolder: "LocalBooks")
        }
        localContentCache.removeValue(forKey: book.id)
        store.saveLocalBooks(localBooks)
        store.saveShelfBooks(shelfBooks)
        showToast("已删除本地文档「\(book.title)」")
    }

    // MARK: - 文库搜索（相关度评分 + 同名跨源聚合 + 持久化搜索历史）

    var aggregatedBookSearchResults: [AggregatedSearchBook] {
        let weights = Dictionary(uniqueKeysWithValues: bookSources.map { ($0.bookSourceUrl, $0.weight) })
        return SearchRelevance.aggregate(
            books: bookSearchResults,
            query: bookSearchQuery,
            matchMode: bookSearchMatchMode,
            sortMode: bookSearchSortMode,
            mediaFilter: bookSearchMediaFilter,
            onlyWithCover: bookSearchOnlyWithCover,
            sourceWeights: weights
        )
    }

    func searchBooks(_ rawQuery: String) {
        let query = rawQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return }
        bookSearchQuery = query
        recordBookSearchHistory(query)

        bookSearchTask?.cancel()
        let enabledSources = bookSources.filter { $0.enabled && ($0.isBuiltinApi || !($0.searchUrl ?? "").isEmpty) }
        guard !enabledSources.isEmpty else {
            showToast("请先在「我的 → 书源管理」导入并启用书源")
            return
        }
        bookSearchResults = []
        isSearchingBooks = true
        bookSearchChecked = 0
        bookSearchTotal = enabledSources.count

        bookSearchTask = Task { [weak self] in
            guard let self else { return }
            let maxConcurrent = max(4, min(20, self.settings.searchConcurrency))
            await withTaskGroup(of: [BookItem].self) { group in
                var idx = 0
                while idx < min(maxConcurrent, enabledSources.count) {
                    let s = enabledSources[idx]
                    group.addTask { (try? await self.bookEngine.searchSingleSource(s, query: query, isBulk: true)) ?? [] }
                    idx += 1
                }
                var seen = Set<String>()
                while let batch = await group.next() {
                    if Task.isCancelled { break }
                    self.bookSearchChecked += 1
                    let unique = batch.filter { seen.insert("\($0.sourceId)|\($0.bookUrl)|\($0.title)").inserted }
                    if !unique.isEmpty {
                        self.bookSearchResults.append(contentsOf: unique)
                    }
                    if idx < enabledSources.count {
                        let nextSrc = enabledSources[idx]
                        group.addTask { (try? await self.bookEngine.searchSingleSource(nextSrc, query: query, isBulk: true)) ?? [] }
                        idx += 1
                    }
                }
            }
            self.isSearchingBooks = false
        }
    }

    func stopBookSearch() {
        bookSearchTask?.cancel()
        isSearchingBooks = false
    }

    private func recordBookSearchHistory(_ query: String) {
        var hist = settings.bookSearchHistory.filter { $0 != query }
        hist.insert(query, at: 0)
        settings.bookSearchHistory = Array(hist.prefix(20))
        store.saveSettings(settings)
    }

    func removeBookSearchHistory(_ keyword: String) {
        settings.bookSearchHistory.removeAll { $0 == keyword }
        store.saveSettings(settings)
    }

    func clearBookSearchHistory() {
        settings.bookSearchHistory = []
        store.saveSettings(settings)
    }

    // MARK: - 全网并发换源（繁简归一 + 书名去噪 + 搜作者 + 后台续搜保留结果）

    func startAltSourceSearch(for book: BookItem, forceRestart: Bool = false) {
        if !forceRestart && altSourceBook?.id == book.id && (isSearchingAltSources || !altSourceResults.isEmpty) {
            return
        }
        altSearchTask?.cancel()
        altSourceBook = book
        altSourceResults = []
        let targets = bookSources.filter {
            $0.enabled && $0.mediaType == book.mediaType && ($0.isBuiltinApi || !($0.searchUrl ?? "").isEmpty)
        }
        altSourceChecked = 0
        altSourceTotal = targets.count
        guard !targets.isEmpty else {
            showToast("当前没有可用于换源的同类书源")
            return
        }
        isSearchingAltSources = true
        let cleanTitle = SearchRelevance.bestSwapQuery(for: book.title)
        let cleanAuthor = book.author.trimmingCharacters(in: .whitespacesAndNewlines)
        let searchKey = (altSearchByAuthor && !cleanAuthor.isEmpty && cleanAuthor != "未知作者" && cleanAuthor != "佚名")
            ? cleanAuthor
            : cleanTitle
        let targetTitleNorm = SearchRelevance.normalizeKey(cleanTitle)
        let targetAuthorNorm = SearchRelevance.normalizeKey(cleanAuthor)

        altSearchTask = Task { [weak self] in
            guard let self else { return }
            let maxConcurrent = max(6, min(20, self.settings.searchConcurrency))
            await withTaskGroup(of: [BookItem].self) { group in
                var idx = 0
                while idx < min(maxConcurrent, targets.count) {
                    let s = targets[idx]
                    group.addTask { (try? await self.bookEngine.searchSingleSource(s, query: searchKey, isBulk: true)) ?? [] }
                    idx += 1
                }
                var seen = Set<String>()
                while let batch = await group.next() {
                    if Task.isCancelled { break }
                    self.altSourceChecked += 1
                    let matched = batch.filter { cand in
                        guard !SearchRelevance.isDirtyResult(cand) else { return false }
                        let cTitle = SearchRelevance.normalizeKey(cand.title)
                        let cAuthor = SearchRelevance.normalizeKey(cand.author)
                        let ok: Bool
                        if self.altSearchByAuthor && !targetAuthorNorm.isEmpty {
                            ok = cAuthor.contains(targetAuthorNorm) || cTitle.contains(targetTitleNorm)
                        } else if self.altStrictTitleMatch {
                            ok = cTitle == targetTitleNorm
                        } else {
                            ok = cTitle.contains(targetTitleNorm) || targetTitleNorm.contains(cTitle)
                        }
                        return ok && seen.insert("\(cand.sourceId)|\(cand.bookUrl)").inserted
                    }
                    if !matched.isEmpty {
                        self.altSourceResults.append(contentsOf: matched)
                    }
                    if idx < targets.count {
                        let nextSrc = targets[idx]
                        group.addTask { (try? await self.bookEngine.searchSingleSource(nextSrc, query: searchKey, isBulk: true)) ?? [] }
                        idx += 1
                    }
                }
            }
            self.isSearchingAltSources = false
        }
    }

    func stopAltSourceSearch() {
        altSearchTask?.cancel()
        isSearchingAltSources = false
    }

    func applyAltSource(_ candidate: BookItem) {
        var switched = candidate
        if let old = openedBook {
            switched.inShelf = old.inShelf
            switched.lastChapterIndex = old.lastChapterIndex
            switched.lastChapterTitle = old.lastChapterTitle
            if let sIdx = shelfBooks.firstIndex(where: { $0.id == old.id }) {
                shelfBooks[sIdx] = switched
                store.saveShelfBooks(shelfBooks)
            }
        }
        showToast("已切换至书源「\(candidate.sourceName)」")
        openBookDetail(switched)
    }

    // MARK: - 书籍详情与阅读器

    func openBookDetail(_ book: BookItem) {
        var resolved = book
        if let saved = shelfBooks.first(where: { $0.id == book.id }) {
            resolved.inShelf = true
            resolved.lastChapterIndex = saved.lastChapterIndex
            resolved.lastChapterTitle = saved.lastChapterTitle
        }
        openedBook = resolved
        openedChapters = []
        bookDetailError = nil
        bookDetailVerifyUrl = nil
        recordBookHistory(resolved)

        if resolved.isLocal {
            loadLocalChaptersAsync(for: resolved)
            return
        }

        guard let source = bookSources.first(where: { $0.bookSourceUrl == resolved.sourceId }) else {
            bookDetailError = "未找到对应书源，可能已被删除，请使用全网换源。"
            return
        }

        isLoadingBookDetail = true
        Task { [weak self] in
            guard let self else { return }
            do {
                let (updated, chapters) = try await bookEngine.fetchBookDetailAndToc(book: resolved, source: source)
                self.openedBook = updated
                self.openedChapters = chapters
                self.isLoadingBookDetail = false
                if chapters.isEmpty {
                    self.bookDetailError = "当前书源未解析到目录，可点击「网页验证」或「全网换源」。"
                    self.bookDetailVerifyUrl = resolved.bookUrl
                }
            } catch let verifyErr as SourceVerificationRequiredError {
                self.isLoadingBookDetail = false
                self.bookDetailError = verifyErr.reason
                self.bookDetailVerifyUrl = verifyErr.targetUrl
            } catch {
                self.isLoadingBookDetail = false
                self.bookDetailError = error.localizedDescription
            }
        }
    }

    private func loadLocalChaptersAsync(for book: BookItem) {
        if let cached = localContentCache[book.id] {
            openedChapters = cached.chapters.enumerated().map { i, item in
                ChapterItem(index: i, title: item.title, url: "local://\(i)")
            }
            return
        }
        isLoadingBookDetail = true
        Task { [weak self] in
            guard let self else { return }
            if let parsed = await LocalBookImporter.loadChapters(for: book, store: self.store) {
                self.localContentCache[book.id] = parsed
                self.openedChapters = parsed.chapters.enumerated().map { i, item in
                    ChapterItem(index: i, title: item.title, url: "local://\(i)")
                }
                self.isLoadingBookDetail = false
            } else {
                self.isLoadingBookDetail = false
                self.bookDetailError = "本地文件不存在或无法解析"
            }
        }
    }

    func openReader(book: BookItem, chapterIndex: Int? = nil) {
        activeReaderBook = book
        let targetIdx = max(0, min(max(0, openedChapters.count - 1), chapterIndex ?? book.lastChapterIndex))
        loadReaderChapter(index: targetIdx)
    }

    func loadReaderChapter(index: Int) {
        guard let book = activeReaderBook, !openedChapters.isEmpty else { return }
        let safeIdx = max(0, min(openedChapters.count - 1, index))
        readerChapterIndex = safeIdx
        let chapter = openedChapters[safeIdx]
        chapterError = nil
        chapterVerifyUrl = nil
        updateReadingProgress(book: book, chapterIndex: safeIdx, chapterTitle: chapter.title, total: openedChapters.count)

        if book.isLocal {
            isLoadingChapter = true
            Task { [weak self] in
                guard let self else { return }
                let content: LocalBookImporter.LocalParsedContent?
                if let hit = self.localContentCache[book.id] {
                    content = hit
                } else {
                    let loaded = await LocalBookImporter.loadChapters(for: book, store: self.store)
                    if let loaded { self.localContentCache[book.id] = loaded }
                    content = loaded
                }
                if let parsed = content, safeIdx < parsed.chapters.count {
                    let chData = parsed.chapters[safeIdx]
                    self.readerNovelText = chData.text
                    self.readerComicPages = chData.comicPaths.enumerated().map { idx, relPath in
                        let abs = self.resolveLocalPath(relPath, fallbackSubfolder: "LocalBooks") ?? relPath
                        return ComicPageItem(index: idx, url: "", headers: [:], localPath: abs)
                    }
                    self.isLoadingChapter = false
                } else {
                    self.isLoadingChapter = false
                    self.chapterError = "无法读取本地章节"
                }
            }
            return
        }

        guard let source = bookSources.first(where: { $0.bookSourceUrl == book.sourceId }) else {
            chapterError = "书源缺失，请返回换源"
            return
        }

        isLoadingChapter = true
        readerNovelText = ""
        readerComicPages = []
        Task { [weak self] in
            guard let self else { return }
            do {
                let (text, pages) = try await bookEngine.fetchChapterContent(chapter: chapter, source: source, book: book)
                self.readerNovelText = text
                self.readerComicPages = pages
                self.isLoadingChapter = false
                if book.mediaType == .novel && text.isEmpty {
                    self.chapterError = "正文为空，可能站点需要网页验证或已改版"
                    self.chapterVerifyUrl = chapter.url
                } else if book.mediaType == .comic && pages.isEmpty {
                    self.chapterError = "未解析到漫画图页，可尝试点击原网页验证或换源"
                    self.chapterVerifyUrl = chapter.url
                }
            } catch let verifyErr as SourceVerificationRequiredError {
                self.isLoadingChapter = false
                self.chapterError = verifyErr.reason
                self.chapterVerifyUrl = verifyErr.targetUrl
            } catch {
                self.isLoadingChapter = false
                self.chapterError = error.localizedDescription
            }
        }
    }

    private func updateReadingProgress(book: BookItem, chapterIndex: Int, chapterTitle: String, total: Int) {
        var updated = book
        updated.lastChapterIndex = chapterIndex
        updated.lastChapterTitle = chapterTitle
        updated.totalChapters = total
        updated.lastReadAt = Date().timeIntervalSince1970

        if activeReaderBook?.id == book.id { activeReaderBook = updated }
        if openedBook?.id == book.id { openedBook = updated }
        if let idx = shelfBooks.firstIndex(where: { $0.id == book.id }) {
            shelfBooks[idx] = updated
            store.saveShelfBooks(shelfBooks)
        }
        if let idx = localBooks.firstIndex(where: { $0.id == book.id }) {
            localBooks[idx] = updated
            store.saveLocalBooks(localBooks)
        }
        recordBookHistory(updated)
    }

    private func recordBookHistory(_ book: BookItem) {
        var item = book
        item.lastReadAt = Date().timeIntervalSince1970
        historyBooks.removeAll { $0.id == book.id }
        historyBooks.insert(item, at: 0)
        historyBooks = Array(historyBooks.prefix(80))
        store.saveHistoryBooks(historyBooks)
    }

    func removeBookHistoryItem(_ id: String) {
        historyBooks.removeAll { $0.id == id }
        store.saveHistoryBooks(historyBooks)
    }

    func clearBookHistory() {
        historyBooks = []
        store.saveHistoryBooks([])
        showToast("已清空阅读浏览记录")
    }

    // MARK: - 五大网盘登录状态与管理（全面委托 CloudDriveService）

    func isCloudLoggedIn(_ provider: CloudDriveProvider) -> Bool {
        _ = cloudCookieRevision
        return CloudDriveService.shared.isLoggedIn(provider)
    }

    func isCloudDriveLoggedIn(_ provider: CloudDriveProvider) -> Bool {
        isCloudLoggedIn(provider)
    }

    func cloudCredential(for provider: CloudDriveProvider) -> CloudDriveCredentialRecord {
        _ = cloudCookieRevision
        return CloudDriveService.shared.credential(for: provider)
    }

    func saveManualCloudCredential(provider: CloudDriveProvider, rawInput: String) -> (ok: Bool, message: String) {
        let res = CloudDriveService.shared.saveManualCredential(provider: provider, rawInput: rawInput)
        cloudCookieRevision += 1
        showToast(res.message)
        return (res.ok, res.message)
    }

    func verifyCloudAccount(_ provider: CloudDriveProvider) async -> (ok: Bool, detail: String) {
        let res = await CloudDriveService.shared.verifyAccount(provider)
        cloudCookieRevision += 1
        showToast(res.detail)
        return (res.ok, res.detail)
    }

    func verifyCloudDriveAccount(_ provider: CloudDriveProvider) async -> (ok: Bool, detail: String) {
        await verifyCloudAccount(provider)
    }

    func clearCloudCredentials(provider: CloudDriveProvider? = nil) {
        Task { [weak self] in
            await CloudDriveService.shared.clearCredentials(provider: provider)
            await MainActor.run {
                self?.cloudCookieRevision += 1
                self?.showToast(provider == nil ? "已清除全部网盘凭证" : "已清除\(provider!.displayName)登录凭证")
            }
        }
    }

    func clearCloudDriveCookies(provider: CloudDriveProvider? = nil) {
        clearCloudCredentials(provider: provider)
    }

    func refreshCloudCookieRevision() {
        Task { [weak self] in
            await CloudDriveService.shared.syncFromWebViewCookies()
            await MainActor.run {
                self?.cloudCookieRevision += 1
            }
        }
    }

    // MARK: - 影视放映室（全协议点播 + 个人云盘目录 + 链接推送 + 多仓管理 + 独立直播）

    static func videoSourceRank(_ src: VideoSource) -> (Int, Int, String) {
        let lowPenaltyKeywords = ["课堂", "小学", "初中", "高中", "少儿", "教育", "启蒙", "儿歌", "相声", "戏曲", "曲艺", "健身", "球星", "MV"]
        let isSecondary = lowPenaltyKeywords.contains { src.name.localizedCaseInsensitiveContains($0) } ? 1 : 0
        return (src.kind.sortPriority, isSecondary, src.name)
    }

    static func sortVideoSources(_ list: [VideoSource]) -> [VideoSource] {
        list.sorted { a, b in
            let ra = videoSourceRank(a)
            let rb = videoSourceRank(b)
            if ra.0 != rb.0 { return ra.0 < rb.0 }
            if ra.1 != rb.1 { return ra.1 < rb.1 }
            return ra.2.localizedCompare(rb.2) == .orderedAscending
        }
    }

    var visibleVideoSources: [VideoSource] {
        videoSources.filter { settings.showNsfwVideoSources || !$0.isNsfw }
    }

    var allVodVideoSources: [VideoSource] { visibleVideoSources.filter { !$0.kind.isLive } }
    var allLiveVideoSources: [VideoSource] { visibleVideoSources.filter { $0.kind.isLive } }
    var vodVideoSources: [VideoSource] { visibleVideoSources.filter { !$0.kind.isLive && $0.enabled } }
    var liveVideoSources: [VideoSource] { visibleVideoSources.filter { $0.kind.isLive && $0.enabled } }

    var activeVideoSource: VideoSource? {
        videoSources.first(where: { $0.id == activeVideoSourceId })
    }

    var activeLiveSource: VideoSource? {
        videoSources.first(where: { $0.id == activeLiveSourceId })
    }

    func toggleVideoSourceEnabled(_ sourceId: String) {
        guard let idx = videoSources.firstIndex(where: { $0.id == sourceId }) else { return }
        videoSources[idx].enabled.toggle()
        let nowEnabled = videoSources[idx].enabled
        let name = videoSources[idx].name
        store.saveVideoSources(videoSources)
        if !nowEnabled && activeVideoSourceId == sourceId {
            activeVideoSourceId = vodVideoSources.first?.id ?? ""
            videoFeed = []
            videoCategories = []
            videoFolderStack = []
            if !activeVideoSourceId.isEmpty { loadVideoFeed(reset: true) }
        }
        if !nowEnabled && activeLiveSourceId == sourceId {
            activeLiveSourceId = liveVideoSources.first?.id ?? ""
            liveFeed = []
            liveCategories = []
            if !activeLiveSourceId.isEmpty { loadLiveFeed() }
        }
        showToast(nowEnabled ? "已启用「\(name)」" : "已停用「\(name)」")
    }

    func toggleShowNsfwVideoSources() {
        settings.showNsfwVideoSources.toggle()
        store.saveSettings(settings)
    }

    func updateVideoCustomUserAgent(_ ua: String) {
        settings.videoCustomUserAgent = ua.trimmingCharacters(in: .whitespacesAndNewlines)
        store.saveSettings(settings)
    }

    func syncVideoRepo(_ repo: VideoRepoRecord) async {
        await importVideoConfig(urlOrText: repo.url, customName: repo.name)
    }

    func removeVideoRepo(_ repo: VideoRepoRecord, alsoDeleteSources: Bool = true) {
        if alsoDeleteSources {
            deleteVideoRepo(repo)
        } else {
            videoRepos.removeAll { $0.url == repo.url }
            store.saveVideoRepos(videoRepos)
            showToast("已移除仓库记录「\(repo.name)」")
        }
    }

    func importVideoConfigFromFile(from url: URL) async {
        let granted = url.startAccessingSecurityScopedResource()
        defer { if granted { url.stopAccessingSecurityScopedResource() } }
        guard let data = try? Data(contentsOf: url) else {
            showToast("无法读取所选片源文件")
            return
        }
        let text = String(data: data, encoding: .utf8) ?? String(decoding: data, as: UTF8.self)
        if url.pathExtension.lowercased() == "js" {
            let name = url.deletingPathExtension().lastPathComponent
            let src = VideoSource(
                id: "localjs:\(name)",
                name: name,
                kind: text.contains("MProvider") ? .mangayomiJs : .tvboxJs,
                baseUrl: "local://\(url.lastPathComponent)",
                apiUrl: "local://\(url.lastPathComponent)",
                extSpec: text,
                notes: "本地 JS 扩展脚本"
            )
            videoSources.removeAll { $0.id == src.id }
            videoSources.insert(src, at: 0)
            store.saveVideoSources(videoSources)
            selectVideoSource(src)
            showToast("已导入本地 JS 影视源「\(name)」")
            return
        }
        await importVideoConfig(urlOrText: text, customName: url.deletingPathExtension().lastPathComponent)
    }

    func importVideoConfig(urlOrText: String, customName: String = "") async {
        let trimmed = urlOrText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        do {
            let summary: VideoSourceEngine.ImportSummary
            if trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") {
                summary = try await videoEngine.importFromUrl(trimmed, customUserAgent: settings.videoCustomUserAgent)
            } else {
                summary = VideoSourceEngine.parseAnyVideoConfig(raw: trimmed, sourceUrl: "clipboard://video")
            }
            if !summary.multiRepoUrls.isEmpty {
                lastMultiRepoCandidates = summary.multiRepoUrls
            }
            if summary.sources.isEmpty {
                if summary.skippedAndroidJarCount > 0 {
                    showToast("该配置中有 \(summary.skippedAndroidJarCount) 个 Android 专属插件站，未解析出可用站点")
                } else {
                    showToast("未识别到可用的影视站点或直播源")
                }
                return
            }
            var map = Dictionary(uniqueKeysWithValues: videoSources.map { ($0.id, $0) })
            for s in summary.sources {
                var item = s
                if trimmed.hasPrefix("http") && (item.repoUrl == nil || item.repoUrl?.isEmpty == true) {
                    item.repoUrl = trimmed
                }
                map[item.id] = item
            }
            videoSources = Self.sortVideoSources(Array(map.values))
            store.saveVideoSources(videoSources)

            // 记录已导入的仓库来源（便于一键刷新同步或按仓库删除）
            if trimmed.hasPrefix("http") {
                let repoTitle: String = {
                    if !customName.isEmpty { return customName }
                    if !summary.repoName.isEmpty { return summary.repoName }
                    return URL(string: BookSourceEngine.normalizeUrl(trimmed))?.host ?? "影视仓库"
                }()
                let rec = VideoRepoRecord(
                    url: trimmed,
                    name: repoTitle,
                    totalCount: summary.sources.count + summary.skippedAndroidJarCount,
                    importedCount: summary.sources.count,
                    lastSyncedAt: Date().timeIntervalSince1970
                )
                videoRepos.removeAll { $0.url == trimmed }
                videoRepos.insert(rec, at: 0)
                store.saveVideoRepos(videoRepos)
            }

            // 优先切换到刚导入的最高优先级正经影视点播源（如 金牌/文采秒播、玩偶4K、王子/茉莉蓝光 APP、巴士动漫）
            let sortedImported = Self.sortVideoSources(summary.sources.filter { settings.showNsfwVideoSources || !$0.isNsfw })
            if let preferredVod = sortedImported.first(where: {
                !$0.kind.isLive && $0.kind != .cloudDriveConfig && $0.kind != .personalCloudDrive && $0.kind != .pushLink && $0.kind != .doubanHot
            }) ?? sortedImported.first(where: { !$0.kind.isLive && $0.kind != .cloudDriveConfig })
               ?? sortedImported.first(where: { !$0.kind.isLive }) {
                selectVideoSource(preferredVod)
            } else if activeVideoSourceId.isEmpty, let firstAny = sortedImported.first {
                selectVideoSource(firstAny)
            }
            if let firstLive = sortedImported.first(where: { $0.kind.isLive }) {
                selectLiveSource(firstLive)
            }

            let vodCnt = summary.sources.filter { !$0.kind.isLive }.count
            let liveCnt = summary.sources.filter { $0.kind.isLive }.count
            if summary.skippedAndroidJarCount > 0 {
                showToast("已导入 \(vodCnt) 个影视站 + \(liveCnt) 个直播源（跳过 \(summary.skippedAndroidJarCount) 个 Android 私有站）")
            } else {
                showToast("已导入 \(vodCnt) 个影视站 + \(liveCnt) 个直播源")
            }
        } catch {
            showToast("导入片源失败：\(error.localizedDescription)")
        }
    }

    func deleteVideoRepo(_ repo: VideoRepoRecord) {
        videoRepos.removeAll { $0.url == repo.url }
        store.saveVideoRepos(videoRepos)
        videoSources.removeAll { $0.repoUrl == repo.url }
        store.saveVideoSources(videoSources)
        if !videoSources.contains(where: { $0.id == activeVideoSourceId }) {
            activeVideoSourceId = vodVideoSources.first?.id ?? ""
            videoFeed = []
            videoCategories = []
            if !activeVideoSourceId.isEmpty { loadVideoFeed(reset: true) }
        }
        if !videoSources.contains(where: { $0.id == activeLiveSourceId }) {
            activeLiveSourceId = liveVideoSources.first?.id ?? ""
            liveFeed = []
            liveCategories = []
            if !activeLiveSourceId.isEmpty { loadLiveFeed() }
        }
        showToast("已移除仓库「\(repo.name)」及其关联站点")
    }

    func selectVideoSource(_ source: VideoSource) {
        if source.kind.isLive {
            selectLiveSource(source)
            return
        }
        activeVideoSourceId = source.id
        settings.lastVideoSourceId = source.id
        store.saveSettings(settings)
        activeVideoCategoryId = ""
        videoCategories = []
        videoFolderStack = []
        loadVideoFeed(reset: true)
    }

    func selectVideoCategory(_ catId: String) {
        activeVideoCategoryId = catId
        videoFolderStack = []
        loadVideoFeed(reset: true)
    }

    func enterVideoFolder(_ item: VideoItem) {
        videoFolderStack.append((id: item.link, title: item.title))
        loadVideoFeed(reset: true)
    }

    func popVideoFolder() {
        guard !videoFolderStack.isEmpty else { return }
        videoFolderStack.removeLast()
        loadVideoFeed(reset: true)
    }

    func popToVideoRootFolder() {
        guard !videoFolderStack.isEmpty else { return }
        videoFolderStack.removeAll()
        loadVideoFeed(reset: true)
    }

    /// 推送直链或网盘分享链接立即构造可播放 VideoItem
    func makePushedVideoItem(from rawText: String) -> VideoItem? {
        let trimmed = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let shares = CloudDriveService.extractShareUrls(from: trimmed)
        if let first = shares.first {
            return VideoItem(
                id: "push:\(VideoSourceEngine.stableHash(first.url))",
                title: "\(first.provider.displayName)分享放映",
                catalogCode: BookSourceEngine.catalogCode(prefix: "PS", seed: first.url),
                link: trimmed,
                sourceId: activeVideoSourceId.isEmpty ? "push_local" : activeVideoSourceId,
                sourceName: "\(first.provider.shortName)分享推送",
                status: "网盘直连"
            )
        }
        if trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") {
            let name = URL(string: trimmed)?.deletingPathExtension().lastPathComponent ?? "推送视频"
            return VideoItem(
                id: "push:\(VideoSourceEngine.stableHash(trimmed))",
                title: name.isEmpty ? "推送直链放映" : name,
                catalogCode: BookSourceEngine.catalogCode(prefix: "PS", seed: trimmed),
                link: trimmed,
                sourceId: activeVideoSourceId.isEmpty ? "push_local" : activeVideoSourceId,
                sourceName: "直链推送",
                status: "直链"
            )
        }
        return nil
    }

    func selectLiveSource(_ source: VideoSource) {
        activeLiveSourceId = source.id
        activeLiveCategoryId = ""
        liveCategories = []
        loadLiveFeed()
    }

    func selectLiveCategory(_ catId: String) {
        activeLiveCategoryId = catId
        loadLiveFeed()
    }

    func loadLiveFeed() {
        liveFeedTask?.cancel()
        guard let source = activeLiveSource else {
            liveFeed = []
            return
        }
        isLoadingLive = true
        liveError = nil
        liveFeedTask = Task { [weak self] in
            guard let self else { return }
            do {
                let (cats, items, _) = try await videoEngine.fetchFeed(
                    source: source,
                    categoryId: self.activeLiveCategoryId,
                    page: 1
                )
                guard !Task.isCancelled else { return }
                self.liveCategories = cats
                self.liveFeed = items
                self.isLoadingLive = false
                if items.isEmpty {
                    self.liveError = "当前直播单未解析出可用频道，可切换其他直播源"
                }
            } catch {
                guard !Task.isCancelled else { return }
                self.isLoadingLive = false
                self.liveError = error.localizedDescription
            }
        }
    }

    func deleteVideoSource(_ sourceId: String) {
        videoSources.removeAll { $0.id == sourceId }
        store.saveVideoSources(videoSources)
        if activeVideoSourceId == sourceId {
            activeVideoSourceId = vodVideoSources.first?.id ?? ""
            videoFeed = []
            videoCategories = []
            videoFolderStack = []
            if !activeVideoSourceId.isEmpty { loadVideoFeed(reset: true) }
        }
        if activeLiveSourceId == sourceId {
            activeLiveSourceId = liveVideoSources.first?.id ?? ""
            liveFeed = []
            liveCategories = []
            if !activeLiveSourceId.isEmpty { loadLiveFeed() }
        }
        showToast("已删除影视站点")
    }

    func clearAllVideoSources() {
        videoFeedTask?.cancel()
        liveFeedTask?.cancel()
        videoSources = []
        videoRepos = []
        activeVideoSourceId = ""
        activeLiveSourceId = ""
        videoCategories = []
        videoFolderStack = []
        videoFeed = []
        liveCategories = []
        liveFeed = []
        store.saveVideoSources([])
        store.saveVideoRepos([])
        showToast("已清空所有影视与直播站点")
    }

    func loadVideoFeed(reset: Bool) {
        videoFeedTask?.cancel()
        guard let source = activeVideoSource else {
            videoFeed = []
            return
        }
        if source.kind == .cloudDriveConfig || source.kind == .pushLink {
            videoCategories = []
            videoFeed = []
            videoError = nil
            isLoadingVideos = false
            videoHasMore = false
            return
        }
        let nextPage = reset ? 1 : (videoPage + 1)
        let currentFolderId = videoFolderStack.last?.id ?? ""
        isLoadingVideos = true
        videoError = nil
        if reset { videoFeed = [] }

        videoFeedTask = Task { [weak self] in
            guard let self else { return }
            do {
                let (cats, items, hasMore) = try await videoEngine.fetchFeed(
                    source: source,
                    categoryId: self.activeVideoCategoryId,
                    page: nextPage,
                    folderId: currentFolderId
                )
                guard !Task.isCancelled else { return }
                if !cats.isEmpty && self.videoCategories.isEmpty {
                    self.videoCategories = cats
                }
                if reset {
                    self.videoFeed = items
                } else {
                    let seen = Set(self.videoFeed.map(\.id))
                    self.videoFeed.append(contentsOf: items.filter { !seen.contains($0.id) })
                }
                self.videoPage = nextPage
                self.videoHasMore = hasMore
                self.isLoadingVideos = false
                if self.videoFeed.isEmpty {
                    self.videoError = source.kind == .personalCloudDrive
                        ? "当前云盘目录暂无视频文件，或请先前往「配置中心」完成该网盘登录。"
                        : "当前站点暂未返回片单，可切换站点或刷新重试"
                }
            } catch {
                guard !Task.isCancelled else { return }
                self.isLoadingVideos = false
                self.videoError = error.localizedDescription
            }
        }
    }

    func searchVideos(_ rawQuery: String) {
        let query = rawQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return }
        videoSearchQuery = query
        var hist = settings.videoSearchHistory.filter { $0 != query }
        hist.insert(query, at: 0)
        settings.videoSearchHistory = Array(hist.prefix(20))
        store.saveSettings(settings)

        videoSearchTask?.cancel()
        let targets = Self.sortVideoSources(visibleVideoSources.filter {
            $0.enabled && $0.searchable && !$0.kind.isLive && $0.kind != .cloudDriveConfig && $0.kind != .personalCloudDrive && $0.kind != .pushLink && $0.kind != .doubanHot
        })
        let localMatched = localVideos.filter { $0.title.localizedCaseInsensitiveContains(query) }
        videoSearchResults = localMatched

        guard !targets.isEmpty else {
            if localMatched.isEmpty { showToast("请先导入支持搜索的影视点播片源") }
            return
        }
        isSearchingVideos = true
        videoSearchChecked = 0
        videoSearchTotal = targets.count

        videoSearchTask = Task { [weak self] in
            guard let self else { return }
            let engine = self.videoEngine
            let maxConcurrent = max(6, min(14, self.settings.searchConcurrency))
            var seen = Set(localMatched.map { "\($0.sourceId)|\($0.link)|\($0.title)" })
            await withTaskGroup(of: [VideoItem].self) { group in
                var idx = 0
                while idx < min(maxConcurrent, targets.count) {
                    let src = targets[idx]
                    group.addTask { await Self.searchSingleVideoSourceWithTimeout(engine: engine, src: src, query: query) }
                    idx += 1
                }
                while let batch = await group.next() {
                    if Task.isCancelled { break }
                    self.videoSearchChecked += 1
                    let unique = batch.filter { seen.insert("\($0.sourceId)|\($0.link)|\($0.title)").inserted }
                    if !unique.isEmpty {
                        self.videoSearchResults.append(contentsOf: unique)
                    }
                    if idx < targets.count {
                        let nextSrc = targets[idx]
                        group.addTask { await Self.searchSingleVideoSourceWithTimeout(engine: engine, src: nextSrc, query: query) }
                        idx += 1
                    }
                }
            }
            self.isSearchingVideos = false
        }
    }

    private nonisolated static func searchSingleVideoSourceWithTimeout(engine: VideoSourceEngine, src: VideoSource, query: String) async -> [VideoItem] {
        await withTaskGroup(of: [VideoItem].self) { g in
            g.addTask {
                (try? await engine.fetchFeed(source: src, page: 1, query: query).items) ?? []
            }
            g.addTask {
                try? await Task.sleep(nanoseconds: 12_000_000_000)
                return []
            }
            let first = await g.next() ?? []
            g.cancelAll()
            return first
        }
    }

    func stopVideoSearch() {
        videoSearchTask?.cancel()
        isSearchingVideos = false
    }

    func removeVideoSearchHistory(_ keyword: String) {
        settings.videoSearchHistory.removeAll { $0 == keyword }
        store.saveSettings(settings)
    }

    func clearVideoSearchHistory() {
        settings.videoSearchHistory = []
        store.saveSettings(settings)
    }

    func toggleVideoWatchlist(_ item: VideoItem) {
        if let idx = videoWatchlist.firstIndex(where: { $0.id == item.id }) {
            videoWatchlist.remove(at: idx)
            showToast("已取消追番")
        } else {
            var copy = item
            copy.inWatchlist = true
            videoWatchlist.insert(copy, at: 0)
            showToast("已加入追番列表")
        }
        store.saveVideoWatchlist(videoWatchlist)
    }

    func recordVideoHistory(_ item: VideoItem, episodeIndex: Int, episodeTitle: String, positionSec: Double, durationSec: Double = 0) {
        var copy = item
        copy.lastEpisodeIndex = episodeIndex
        copy.lastEpisodeTitle = episodeTitle
        copy.lastPositionSec = positionSec
        if durationSec > 1 { copy.lastDurationSec = durationSec }
        copy.lastWatchedAt = Date().timeIntervalSince1970
        videoHistory.removeAll { $0.id == item.id }
        videoHistory.insert(copy, at: 0)
        videoHistory = Array(videoHistory.prefix(80))
        store.saveVideoHistory(videoHistory)

        if let wIdx = videoWatchlist.firstIndex(where: { $0.id == item.id }) {
            videoWatchlist[wIdx].lastEpisodeIndex = episodeIndex
            videoWatchlist[wIdx].lastEpisodeTitle = episodeTitle
            videoWatchlist[wIdx].lastPositionSec = positionSec
            if durationSec > 1 { videoWatchlist[wIdx].lastDurationSec = durationSec }
            videoWatchlist[wIdx].lastWatchedAt = copy.lastWatchedAt
            store.saveVideoWatchlist(videoWatchlist)
        }
    }

    func removeVideoHistoryItem(_ id: String) {
        videoHistory.removeAll { $0.id == id }
        store.saveVideoHistory(videoHistory)
    }

    func clearVideoHistory() {
        videoHistory = []
        store.saveVideoHistory([])
        showToast("已清空影视观看记录")
    }

    func importLocalVideoFile(from url: URL) {
        do {
            let (saved, relPath) = try store.copyImportedFile(from: url, subfolder: "LocalVideos")
            let title = url.deletingPathExtension().lastPathComponent
            let item = VideoItem(
                id: "localvid:\(saved.lastPathComponent)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "LV", seed: saved.lastPathComponent),
                link: relPath,
                sourceId: "local",
                sourceName: "本地放映",
                status: saved.pathExtension.uppercased(),
                isLocal: true,
                localFilePath: relPath,
                lastWatchedAt: Date().timeIntervalSince1970
            )
            localVideos.insert(item, at: 0)
            store.saveLocalVideos(localVideos)
            showToast("已导入本地视频「\(title)」")
        } catch {
            showToast("导入本地视频失败：\(error.localizedDescription)")
        }
    }

    func deleteLocalVideo(_ item: VideoItem) {
        localVideos.removeAll { $0.id == item.id }
        store.removeStoredFile(relativeOrAbsolutePath: item.localFilePath, fallbackSubfolder: "LocalVideos")
        store.saveLocalVideos(localVideos)
        showToast("已删除本地视频")
    }

    // MARK: - 书源编辑保存 & 全量备份导入导出

    func saveEditedBookSource(_ edited: LegadoBookSource, originalUrl: String?) {
        let cleanUrl = edited.bookSourceUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanUrl.isEmpty else {
            showToast("书源 URL 不能为空")
            return
        }
        if let old = originalUrl, old != cleanUrl {
            bookSources.removeAll { $0.bookSourceUrl == old }
            sourceHealthMap.removeValue(forKey: old)
        }
        if let idx = bookSources.firstIndex(where: { $0.bookSourceUrl == cleanUrl }) {
            bookSources[idx] = edited
        } else {
            bookSources.insert(edited, at: 0)
        }
        store.saveBookSources(bookSources)
        showToast("已保存书源「\(edited.bookSourceName)」")
    }

    struct ArchiveBackupBundle: Codable {
        var version: String = "ios-2.1"
        var exportedAt: TimeInterval = Date().timeIntervalSince1970
        var bookSources: [LegadoBookSource] = []
        var videoSources: [VideoSource] = []
        var shelfBooks: [BookItem] = []
        var videoWatchlist: [VideoItem] = []
    }

    func exportBackupArchiveUrl() -> URL? {
        let bundle = ArchiveBackupBundle(
            bookSources: bookSources,
            videoSources: videoSources,
            shelfBooks: shelfBooks,
            videoWatchlist: videoWatchlist
        )
        let enc = JSONEncoder()
        enc.outputFormatting = [.prettyPrinted, .sortedKeys]
        guard let data = try? enc.encode(bundle) else { return nil }
        let df = DateFormatter()
        df.dateFormat = "yyyyMMdd_HHmm"
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("图书馆备份_\(df.string(from: Date())).json")
        do {
            try data.write(to: url, options: .atomic)
            return url
        } catch {
            return nil
        }
    }

    func importBackupOrSourcesFile(from url: URL) {
        let granted = url.startAccessingSecurityScopedResource()
        defer { if granted { url.stopAccessingSecurityScopedResource() } }
        guard let data = try? Data(contentsOf: url) else {
            showToast("无法读取备份文件")
            return
        }
        let decoder = JSONDecoder()
        if let backup = try? decoder.decode(ArchiveBackupBundle.self, from: data),
           (!backup.bookSources.isEmpty || !backup.videoSources.isEmpty || !backup.shelfBooks.isEmpty) {
            if !backup.bookSources.isEmpty { mergeImportedBookSources(backup.bookSources) }
            if !backup.videoSources.isEmpty {
                var vMap = Dictionary(uniqueKeysWithValues: videoSources.map { ($0.id, $0) })
                for v in backup.videoSources { vMap[v.id] = v }
                videoSources = Self.sortVideoSources(Array(vMap.values))
                store.saveVideoSources(videoSources)
                if activeVideoSourceId.isEmpty, let f = vodVideoSources.first { selectVideoSource(f) }
            }
            if !backup.shelfBooks.isEmpty {
                var bMap = Dictionary(uniqueKeysWithValues: shelfBooks.map { ($0.id, $0) })
                for b in backup.shelfBooks { bMap[b.id] = b }
                shelfBooks = Array(bMap.values)
                store.saveShelfBooks(shelfBooks)
            }
            if !backup.videoWatchlist.isEmpty {
                var wMap = Dictionary(uniqueKeysWithValues: videoWatchlist.map { ($0.id, $0) })
                for w in backup.videoWatchlist { wMap[w.id] = w }
                videoWatchlist = Array(wMap.values)
                store.saveVideoWatchlist(videoWatchlist)
            }
            showToast("已恢复备份：书源 \(backup.bookSources.count) / 片源 \(backup.videoSources.count) / 书架 \(backup.shelfBooks.count)")
            return
        }
        if let text = String(data: data, encoding: .utf8) {
            importBookSources(fromText: text)
        } else {
            showToast("未识别的 JSON 文件格式")
        }
    }

    // MARK: - 内置网页认证与定向自动重试路由

    func openWebAuth(
        title: String,
        url: String,
        hint: String? = nil,
        desktopMode: Bool = false,
        customUserAgent: String? = nil,
        retrySourceUrl: String? = nil,
        retryTarget: WebAuthRetryTarget = .none
    ) {
        let effectiveTarget: WebAuthRetryTarget
        if retryTarget != .none {
            effectiveTarget = retryTarget
        } else if let src = retrySourceUrl {
            effectiveTarget = .sourceCheck(src)
        } else {
            effectiveTarget = .none
        }
        activeWebAuth = WebAuthContext(
            title: title,
            url: url,
            hint: hint,
            desktopMode: desktopMode,
            customUserAgent: customUserAgent,
            sourceUrlForRetry: retrySourceUrl,
            retryTarget: effectiveTarget
        )
    }

    func handleWebAuthRetry(for target: WebAuthRetryTarget, fallbackSourceUrl: String? = nil) {
        refreshCloudCookieRevision()
        switch target {
        case .none:
            if let src = fallbackSourceUrl { checkSourceByUrl(src) }
        case .sourceCheck(let srcUrl):
            checkSourceByUrl(srcUrl)
        case .discover(let media):
            refreshActiveDiscover(for: media)
        case .bookDetail:
            if let b = openedBook { openBookDetail(b) }
        case .readerChapter:
            loadReaderChapter(index: readerChapterIndex)
        case .cloudConfig(let provider):
            if let p = provider {
                Task { _ = await verifyCloudAccount(p) }
            }
        case .videoFeed:
            loadVideoFeed(reset: true)
        }
    }

    func handleWebAuthRetry(_ ctx: WebAuthContext) {
        handleWebAuthRetry(for: ctx.retryTarget, fallbackSourceUrl: ctx.sourceUrlForRetry)
    }
}
