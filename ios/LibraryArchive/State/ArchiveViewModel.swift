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
    let sourceUrlForRetry: String?
}

/// 图书馆 iOS 全局状态中心（与 Android v2.5.0 功能架构 1:1 对齐）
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

    // MARK: - 书架 / 本地书籍 / 阅读历史
    @Published var shelfBooks: [BookItem] = []
    @Published var localBooks: [BookItem] = []
    @Published var historyBooks: [BookItem] = []
    @Published var shelfGroup: String = "全部藏书"
    @Published var shelfMediaFilter: MediaFilter = .all
    @Published var shelfSortOption: BookSortOption = .recentRead
    @Published var shelfSelectedIndex: Int = 0
    @Published var shelfViewMode: CatalogViewMode = .grid
    @Published var cloudCookieRevision: Int = 0

    // MARK: - 文库搜索 & 全网换源
    @Published var bookSearchQuery: String = ""
    @Published var bookSearchResults: [BookItem] = []
    @Published var isSearchingBooks: Bool = false
    @Published var bookSearchChecked: Int = 0
    @Published var bookSearchTotal: Int = 0

    @Published var altSourceBook: BookItem? = nil
    @Published var altSourceResults: [BookItem] = []
    @Published var isSearchingAltSources: Bool = false
    @Published var altSourceChecked: Int = 0
    @Published var altSourceTotal: Int = 0
    @Published var altStrictTitleMatch: Bool = true

    // MARK: - 书籍详情与阅读器状态
    @Published var openedBook: BookItem? = nil
    @Published var openedChapters: [ChapterItem] = []
    @Published var isLoadingBookDetail: Bool = false
    @Published var bookDetailError: String? = nil

    @Published var activeReaderBook: BookItem? = nil
    @Published var readerChapterIndex: Int = 0
    @Published var readerNovelText: String = ""
    @Published var readerComicImages: [String] = []
    @Published var isLoadingChapter: Bool = false
    @Published var chapterError: String? = nil

    // 本地 TXT 分章缓存
    private var localChapterCache: [String: [(title: String, content: String)]] = [:]

    // MARK: - 影视放映室状态（片库点播与直播彻底分离，对齐 Android 版）
    @Published var videoSources: [VideoSource] = []
    @Published var activeVideoSourceId: String = ""
    @Published var videoCategories: [VideoCategory] = []
    @Published var activeVideoCategoryId: String = ""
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

    // MARK: - 内置网页认证弹窗（WKWebView + Cookie 自动同步）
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
        let loadedSettings = store.loadSettings()
        self.settings = loadedSettings
        self.discoverChannel = loadedSettings.lastDiscoverChannel
        self.bookSources = store.loadBookSources()
        self.shelfBooks = store.loadShelfBooks()
        self.localBooks = store.loadLocalBooks()
        self.historyBooks = store.loadHistoryBooks()
        self.videoSources = Self.sortVideoSources(store.loadVideoSources())
        self.videoWatchlist = store.loadVideoWatchlist()
        self.videoHistory = store.loadVideoHistory()
        self.localVideos = store.loadLocalVideos()

        // 恢复上次选择的影视点播站点与直播站点（优先正经影视点播源）
        if !loadedSettings.lastVideoSourceId.isEmpty,
           videoSources.contains(where: { $0.id == loadedSettings.lastVideoSourceId && $0.enabled && !$0.kind.isLive }) {
            self.activeVideoSourceId = loadedSettings.lastVideoSourceId
        } else if let firstVod = videoSources.first(where: { $0.enabled && !$0.kind.isLive && $0.kind != .cloudDriveConfig }) {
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

    func refreshActiveDiscover() {
        let ch = discoverChannel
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
                    state.hasMore = !enriched.isEmpty && category.url.contains("{{page")
                    state.isLoading = false
                    if state.books.isEmpty {
                        state.error = "该分类暂未解析到书目，可尝试切换分类或在书源管理中通过网页验证。"
                    }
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

    // MARK: - 书源导入、启停、删除与深度校验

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
            return $0.bookSourceName.localizedCompare($1.bookSourceName) == .orderedAscending
        }
        store.saveBookSources(bookSources)
        showToast("已导入书源：新增 \(added) 个，更新 \(updated) 个")
        if novelDiscover.sourceId.isEmpty { bootstrapChannelIfNeeded(.novel) }
        if comicDiscover.sourceId.isEmpty { bootstrapChannelIfNeeded(.comic) }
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
                // 严格只匹配真正的 FAILED，不冤杀 SLOW
                return health?.state == .failed
            case .enabled:
                return src.enabled
            case .disabled:
                return !src.enabled
            }
        }
    }

    // MARK: - 书架、本地书籍与阅读历史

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

    func importLocalNovelFile(from url: URL) {
        do {
            let savedUrl = try store.copyImportedFile(from: url, subfolder: "LocalBooks")
            let data = try Data(contentsOf: savedUrl)
            let text = BookSourceEngine.decodeText(data, response: URLResponse())
            let chapters = Self.splitLocalNovelChapters(text: text)
            let title = url.deletingPathExtension().lastPathComponent
            let book = BookItem(
                id: "local:\(savedUrl.lastPathComponent)",
                title: title,
                author: "本地导入",
                mediaType: .novel,
                status: "本地TXT · \(chapters.count)章",
                catalogCode: BookSourceEngine.catalogCode(prefix: "LC", seed: savedUrl.lastPathComponent),
                category: "本地文档",
                description: String(text.prefix(160)).trimmingCharacters(in: .whitespacesAndNewlines),
                coverUrl: nil,
                coverReferer: nil,
                sourceId: "local",
                sourceName: "本地藏书",
                bookUrl: savedUrl.path,
                latestChapter: chapters.last?.title ?? "正文",
                wordCount: "\(max(1, text.count / 1000))千字",
                inShelf: true,
                isLocal: true,
                localFilePath: savedUrl.path,
                lastChapterIndex: 0,
                lastChapterTitle: chapters.first?.title ?? "正文",
                totalChapters: chapters.count,
                lastReadAt: Date().timeIntervalSince1970
            )
            localChapterCache[book.id] = chapters
            localBooks.insert(book, at: 0)
            store.saveLocalBooks(localBooks)
            if !shelfBooks.contains(where: { $0.id == book.id }) {
                shelfBooks.insert(book, at: 0)
                store.saveShelfBooks(shelfBooks)
            }
            showToast("已导入本地小说《\(title)》（\(chapters.count) 章）")
        } catch {
            showToast("导入本地文档失败：\(error.localizedDescription)")
        }
    }

    func deleteLocalBook(_ book: BookItem) {
        localBooks.removeAll { $0.id == book.id }
        shelfBooks.removeAll { $0.id == book.id }
        if let p = book.localFilePath {
            try? FileManager.default.removeItem(atPath: p)
        }
        localChapterCache.removeValue(forKey: book.id)
        store.saveLocalBooks(localBooks)
        store.saveShelfBooks(shelfBooks)
        showToast("已删除本地文档「\(book.title)」")
    }

    static func splitLocalNovelChapters(text: String) -> [(title: String, content: String)] {
        let lines = text.components(separatedBy: .newlines)
        let pattern = #"^\s*(第[零一二三四五六七八九十百千万0-9]+[章节回卷集部篇].*|Chapter\s+\d+.*|序章.*|楔子.*|尾声.*)$"#
        let regex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive])

        var result: [(title: String, content: String)] = []
        var curTitle = "序言 / 开始阅读"
        var curLines: [String] = []

        for line in lines {
            let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { continue }
            let range = NSRange(trimmed.startIndex..., in: trimmed)
            if trimmed.count <= 42, regex?.firstMatch(in: trimmed, range: range) != nil {
                if !curLines.isEmpty {
                    result.append((curTitle, curLines.joined(separator: "\n\n")))
                }
                curTitle = trimmed
                curLines = []
            } else {
                curLines.append(trimmed)
            }
        }
        if !curLines.isEmpty {
            result.append((curTitle, curLines.joined(separator: "\n\n")))
        }
        if result.isEmpty {
            return [("正文", text)]
        }
        return result
    }

    // MARK: - 文库搜索（持久化搜索历史）

    func searchBooks(_ rawQuery: String) {
        let query = rawQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return }
        bookSearchQuery = query
        recordBookSearchHistory(query)

        bookSearchTask?.cancel()
        let enabledSources = bookSources.filter { $0.enabled && !($0.searchUrl ?? "").isEmpty }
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
            let maxConcurrent = max(4, min(16, self.settings.searchConcurrency))
            await withTaskGroup(of: [BookItem].self) { group in
                var idx = 0
                while idx < min(maxConcurrent, enabledSources.count) {
                    let s = enabledSources[idx]
                    group.addTask { (try? await self.bookEngine.searchSingleSource(s, query: query)) ?? [] }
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
                        group.addTask { (try? await self.bookEngine.searchSingleSource(nextSrc, query: query)) ?? [] }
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

    // MARK: - 全网并发换源

    func startAltSourceSearch(for book: BookItem, forceRestart: Bool = false) {
        if !forceRestart && altSourceBook?.id == book.id && (isSearchingAltSources || !altSourceResults.isEmpty) {
            return
        }
        altSearchTask?.cancel()
        altSourceBook = book
        altSourceResults = []
        let targets = bookSources.filter {
            $0.enabled && $0.mediaType == book.mediaType && !($0.searchUrl ?? "").isEmpty
        }
        altSourceChecked = 0
        altSourceTotal = targets.count
        guard !targets.isEmpty else {
            showToast("当前没有可用于换源的同类书源")
            return
        }
        isSearchingAltSources = true
        let targetTitle = book.title

        altSearchTask = Task { [weak self] in
            guard let self else { return }
            let maxConcurrent = max(6, min(18, self.settings.searchConcurrency))
            await withTaskGroup(of: [BookItem].self) { group in
                var idx = 0
                while idx < min(maxConcurrent, targets.count) {
                    let s = targets[idx]
                    group.addTask { (try? await self.bookEngine.searchSingleSource(s, query: targetTitle)) ?? [] }
                    idx += 1
                }
                while let batch = await group.next() {
                    if Task.isCancelled { break }
                    self.altSourceChecked += 1
                    let matched = batch.filter { cand in
                        if self.altStrictTitleMatch {
                            return cand.title.localizedCaseInsensitiveCompare(targetTitle) == .orderedSame
                        } else {
                            return cand.title.localizedCaseInsensitiveContains(targetTitle) || targetTitle.localizedCaseInsensitiveContains(cand.title)
                        }
                    }
                    if !matched.isEmpty {
                        self.altSourceResults.append(contentsOf: matched)
                    }
                    if idx < targets.count {
                        let nextSrc = targets[idx]
                        group.addTask { (try? await self.bookEngine.searchSingleSource(nextSrc, query: targetTitle)) ?? [] }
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
        recordBookHistory(resolved)

        if resolved.isLocal {
            loadLocalChapters(for: resolved)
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
                }
            } catch {
                self.isLoadingBookDetail = false
                self.bookDetailError = error.localizedDescription
            }
        }
    }

    private func loadLocalChapters(for book: BookItem) {
        if let cached = localChapterCache[book.id] {
            openedChapters = cached.enumerated().map { i, item in
                ChapterItem(index: i, title: item.title, url: "local://\(i)")
            }
            return
        }
        guard let path = book.localFilePath,
              let data = try? Data(contentsOf: URL(fileURLWithPath: path)) else {
            bookDetailError = "本地文件不存在或已被移除"
            return
        }
        let text = BookSourceEngine.decodeText(data, response: URLResponse())
        let split = Self.splitLocalNovelChapters(text: text)
        localChapterCache[book.id] = split
        openedChapters = split.enumerated().map { i, item in
            ChapterItem(index: i, title: item.title, url: "local://\(i)")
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
        updateReadingProgress(book: book, chapterIndex: safeIdx, chapterTitle: chapter.title, total: openedChapters.count)

        if book.isLocal {
            if localChapterCache[book.id] == nil { loadLocalChapters(for: book) }
            if let list = localChapterCache[book.id], safeIdx < list.count {
                readerNovelText = list[safeIdx].content
                readerComicImages = []
                isLoadingChapter = false
            } else {
                chapterError = "无法读取本地章节"
            }
            return
        }

        guard let source = bookSources.first(where: { $0.bookSourceUrl == book.sourceId }) else {
            chapterError = "书源缺失，请返回换源"
            return
        }

        isLoadingChapter = true
        readerNovelText = ""
        readerComicImages = []
        Task { [weak self] in
            guard let self else { return }
            do {
                let (text, imgs) = try await bookEngine.fetchChapterContent(chapter: chapter, source: source)
                self.readerNovelText = text
                self.readerComicImages = imgs
                self.isLoadingChapter = false
                if book.mediaType == .novel && text.isEmpty {
                    self.chapterError = "正文为空，可能站点需要网页验证或已改版"
                } else if book.mediaType == .comic && imgs.isEmpty {
                    self.chapterError = "未解析到漫画图页"
                }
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

    func clearBookHistory() {
        historyBooks = []
        store.saveHistoryBooks([])
        showToast("已清空阅读浏览记录")
    }

    // MARK: - 影视放映室（点播片库 + 独立直播频道 + 云盘配置）

    static func videoSourceRank(_ src: VideoSource) -> (Int, Int, String) {
        let lowPenaltyKeywords = ["课堂", "小学", "初中", "高中", "少儿", "教育", "启蒙", "儿歌", "相声", "戏曲", "曲艺", "健身", "球星", "戏曲", "MV"]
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

    func hasCloudDriveCookie(domainKeyword: String) -> Bool {
        let cookies = HTTPCookieStorage.shared.cookies ?? []
        return cookies.contains { c in
            c.domain.localizedCaseInsensitiveContains(domainKeyword) && !c.value.isEmpty
        }
    }

    func clearCloudDriveCookies() {
        let domains = ["quark.cn", "uc.cn", "alipan.com", "aliyundrive.com", "115.com", "baidu.com"]
        if let cookies = HTTPCookieStorage.shared.cookies {
            for c in cookies {
                if domains.contains(where: { c.domain.localizedCaseInsensitiveContains($0) }) {
                    HTTPCookieStorage.shared.deleteCookie(c)
                }
            }
        }
        cloudCookieRevision += 1
        showToast("已清除所有网盘登录态 Cookie")
    }

    func refreshCloudCookieRevision() {
        cloudCookieRevision += 1
    }

    var vodVideoSources: [VideoSource] { videoSources.filter { !$0.kind.isLive } }
    var liveVideoSources: [VideoSource] { videoSources.filter { $0.kind.isLive } }

    var activeVideoSource: VideoSource? {
        videoSources.first(where: { $0.id == activeVideoSourceId })
    }

    var activeLiveSource: VideoSource? {
        videoSources.first(where: { $0.id == activeLiveSourceId })
    }

    func importVideoConfig(urlOrText: String) async {
        let trimmed = urlOrText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        do {
            let summary: VideoSourceEngine.ImportSummary
            if trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") {
                summary = try await videoEngine.importFromUrl(trimmed)
            } else {
                summary = VideoSourceEngine.parseAnyVideoConfig(raw: trimmed, sourceUrl: "clipboard://video")
            }
            if summary.sources.isEmpty {
                if summary.skippedAndroidJarCount > 0 {
                    showToast("该配置均为 Android DEX 私有插件（\(summary.skippedAndroidJarCount) 个），iOS 沙箱无法直接运行 DEX")
                } else {
                    showToast("未识别到可用的影视站点或直播源")
                }
                return
            }
            var map = Dictionary(uniqueKeysWithValues: videoSources.map { ($0.id, $0) })
            for s in summary.sources { map[s.id] = s }
            videoSources = Self.sortVideoSources(Array(map.values))
            store.saveVideoSources(videoSources)

            // 优先切换到刚导入的最高优先级正经电影/剧集点播源（如 金牌/文采秒播、王子/茉莉蓝光 APP、CMS、巴士动漫）
            let sortedImported = Self.sortVideoSources(summary.sources)
            if let preferredVod = sortedImported.first(where: { !$0.kind.isLive && $0.kind != .cloudDriveConfig && $0.kind != .doubanHot })
                ?? sortedImported.first(where: { !$0.kind.isLive && $0.kind != .cloudDriveConfig })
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
                showToast("已导入 \(vodCnt) 个影视站 + \(liveCnt) 个直播源（跳过 \(summary.skippedAndroidJarCount) 个 Android JAR 站）")
            } else {
                showToast("已导入 \(vodCnt) 个影视站 + \(liveCnt) 个直播源")
            }
        } catch {
            showToast("导入片源失败：\(error.localizedDescription)")
        }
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
        loadVideoFeed(reset: true)
    }

    func selectVideoCategory(_ catId: String) {
        activeVideoCategoryId = catId
        loadVideoFeed(reset: true)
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
        activeVideoSourceId = ""
        activeLiveSourceId = ""
        videoCategories = []
        videoFeed = []
        liveCategories = []
        liveFeed = []
        store.saveVideoSources([])
        showToast("已清空所有影视与直播站点")
    }

    func loadVideoFeed(reset: Bool) {
        videoFeedTask?.cancel()
        guard let source = activeVideoSource else {
            videoFeed = []
            return
        }
        if source.kind == .cloudDriveConfig {
            videoCategories = []
            videoFeed = []
            videoError = nil
            isLoadingVideos = false
            videoHasMore = false
            return
        }
        let nextPage = reset ? 1 : (videoPage + 1)
        isLoadingVideos = true
        videoError = nil
        if reset { videoFeed = [] }

        videoFeedTask = Task { [weak self] in
            guard let self else { return }
            do {
                let (cats, items, hasMore) = try await videoEngine.fetchFeed(
                    source: source,
                    categoryId: self.activeVideoCategoryId,
                    page: nextPage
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
                    self.videoError = "当前站点暂未返回片单，可切换站点或刷新重试"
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
        let targets = Self.sortVideoSources(videoSources.filter {
            $0.enabled && !$0.kind.isLive && $0.kind != .cloudDriveConfig && $0.kind != .doubanHot
        })
        guard !targets.isEmpty else {
            showToast("请先导入支持搜索的影视点播片源")
            return
        }
        videoSearchResults = []
        isSearchingVideos = true
        videoSearchTask = Task { [weak self] in
            guard let self else { return }
            await withTaskGroup(of: [VideoItem].self) { group in
                for src in targets.prefix(12) {
                    group.addTask { (try? await self.videoEngine.fetchFeed(source: src, page: 1, query: query).items) ?? [] }
                }
                for await batch in group {
                    if Task.isCancelled { break }
                    self.videoSearchResults.append(contentsOf: batch)
                }
            }
            self.isSearchingVideos = false
        }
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

    func recordVideoHistory(_ item: VideoItem, episodeIndex: Int, episodeTitle: String, positionSec: Double) {
        var copy = item
        copy.lastEpisodeIndex = episodeIndex
        copy.lastEpisodeTitle = episodeTitle
        copy.lastPositionSec = positionSec
        copy.lastWatchedAt = Date().timeIntervalSince1970
        videoHistory.removeAll { $0.id == item.id }
        videoHistory.insert(copy, at: 0)
        videoHistory = Array(videoHistory.prefix(60))
        store.saveVideoHistory(videoHistory)
    }

    func clearVideoHistory() {
        videoHistory = []
        store.saveVideoHistory([])
        showToast("已清空影视观看记录")
    }

    func importLocalVideoFile(from url: URL) {
        do {
            let saved = try store.copyImportedFile(from: url, subfolder: "LocalVideos")
            let title = url.deletingPathExtension().lastPathComponent
            let item = VideoItem(
                id: "localvid:\(saved.lastPathComponent)",
                title: title,
                catalogCode: BookSourceEngine.catalogCode(prefix: "LV", seed: saved.lastPathComponent),
                link: saved.absoluteString,
                sourceId: "local",
                sourceName: "本地放映",
                status: saved.pathExtension.uppercased(),
                isLocal: true,
                localFilePath: saved.path,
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
        if let p = item.localFilePath {
            try? FileManager.default.removeItem(atPath: p)
        }
        store.saveLocalVideos(localVideos)
        showToast("已删除本地视频")
    }

    // MARK: - 书源编辑保存 & 全量备份导入导出（支持跨端无缝迁移）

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
        var version: String = "ios-1.0"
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
                videoSources = Array(vMap.values)
                store.saveVideoSources(videoSources)
                if activeVideoSourceId.isEmpty, let f = videoSources.first { selectVideoSource(f) }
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
        // 回退按普通 Legado 书源 JSON 导入
        if let text = String(data: data, encoding: .utf8) {
            importBookSources(fromText: text)
        } else {
            showToast("未识别的 JSON 文件格式")
        }
    }

    // MARK: - 打开内置网页验证并在完成后自动同步 Cookie + 单源复测

    func openWebAuth(title: String, url: String, retrySourceUrl: String? = nil) {
        activeWebAuth = WebAuthContext(title: title, url: url, sourceUrlForRetry: retrySourceUrl)
    }
}
