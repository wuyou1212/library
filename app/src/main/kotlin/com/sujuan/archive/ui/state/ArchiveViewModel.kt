package com.sujuan.archive.ui.state

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sujuan.archive.CrashLogger
import com.sujuan.archive.data.engine.BookSourceEngine
import com.sujuan.archive.data.engine.DetectedVideoImportKind
import com.sujuan.archive.data.engine.LocalBookImporter
import com.sujuan.archive.data.engine.NovelTtsController
import com.sujuan.archive.data.engine.SearchEvent
import com.sujuan.archive.data.engine.SearchRelevance
import com.sujuan.archive.data.engine.TtsUiState
import com.sujuan.archive.data.engine.VideoSearchEvent
import com.sujuan.archive.data.engine.VideoSourceEngine
import com.sujuan.archive.data.model.AggregatedSearchBook
import com.sujuan.archive.data.model.ArchiveSettings
import com.sujuan.archive.data.model.ArchiveThemePreset
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.BookSortOption
import com.sujuan.archive.data.model.CatalogViewMode
import com.sujuan.archive.data.model.ChapterContent
import com.sujuan.archive.data.model.ChapterItem
import com.sujuan.archive.data.model.ComicReadingMode
import com.sujuan.archive.data.model.ExploreCategory
import com.sujuan.archive.data.model.LegadoBookSource
import com.sujuan.archive.data.model.LocalImportProgress
import com.sujuan.archive.data.model.MediaFilter
import com.sujuan.archive.data.model.MediaType
import com.sujuan.archive.data.model.ReaderPaperTheme
import com.sujuan.archive.data.model.SearchMatchMode
import com.sujuan.archive.data.model.SearchSortMode
import com.sujuan.archive.data.model.SourceCheckResult
import com.sujuan.archive.data.model.SourceDebugStep
import com.sujuan.archive.data.model.SourceHealthState
import com.sujuan.archive.data.model.SourceSubscription
import com.sujuan.archive.data.model.SourceVerificationRequiredException
import com.sujuan.archive.data.model.TvBoxActionDialogState
import com.sujuan.archive.data.model.VideoCategory
import com.sujuan.archive.data.model.VideoEpisode
import com.sujuan.archive.data.model.VideoFeedMode
import com.sujuan.archive.data.model.VideoItem
import com.sujuan.archive.data.model.VideoRepoRecord
import com.sujuan.archive.data.model.VideoSource
import com.sujuan.archive.data.model.VideoSourceKind
import com.sujuan.archive.data.model.VideoSourcePreferenceItem
import com.sujuan.archive.data.model.VideoStreamCandidate
import com.sujuan.archive.data.repository.ArchiveRepository
import com.sujuan.archive.data.seed.ShowcaseCatalog
import com.sujuan.archive.data.seed.VideoShowcaseCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

const val DISCOVER_BUILTIN_SOURCE_ID = "builtin:showcase"

/**
 * 书源搜索页状态（支持相关性排序、精准匹配、同名多源聚合、按书源分组/单源过滤）
 */
data class SearchUiState(
  val query: String = "",
  val mediaFilter: MediaFilter = MediaFilter.ALL,
  val matchMode: SearchMatchMode = SearchMatchMode.SMART,
  val sortMode: SearchSortMode = SearchSortMode.RELEVANCE,
  val aggregateSameTitle: Boolean = true,
  val selectedSourceGroup: String = "全部分组",
  val onlyWithCover: Boolean = false,
  val isSearching: Boolean = false,
  val completedSources: Int = 0,
  val totalSources: Int = 0,
  val rawTotalCount: Int = 0,
  val filteredOutNoiseCount: Int = 0,
  val aggregatedResults: List<AggregatedSearchBook> = emptyList(),
  val recentQueries: List<String> = emptyList(),
  val statusHint: String = "",
)

/**
 * 书籍详情页与全网换源状态
 */
data class DetailUiState(
  val book: BookItem? = null,
  val chapters: List<ChapterItem> = emptyList(),
  val isLoadingToc: Boolean = false,
  val error: String? = null,
  val verificationUrl: String? = null,
  val reverseOrder: Boolean = false,
  /** 已知同书多源（来自搜索页同名聚合 + 全网换源精准命中） */
  val alternativeSources: List<BookItem> = emptyList(),
  val isSearchingAlternatives: Boolean = false,
  val altCompletedSources: Int = 0,
  val altTotalSources: Int = 0,
  val altRelaxedMatch: Boolean = false,
  val altByAuthor: Boolean = false,
  val altGroupFilter: String = "全部分组",
  /** 换源附加元数据：key = "$sourceId|$bookUrl" */
  val altChapterCounts: Map<String, Int> = emptyMap(),
  val altWordCounts: Map<String, String> = emptyMap(),
  val swapQueryHint: String = "",
)

/**
 * 书源广场 · 独立分类榜单分页状态
 */
data class ExploreFeedUiState(
  val source: LegadoBookSource? = null,
  val category: ExploreCategory? = null,
  val books: List<BookItem> = emptyList(),
  val page: Int = 1,
  val isLoading: Boolean = false,
  val hasMore: Boolean = true,
  val error: String? = null,
  val verificationUrl: String? = null,
)

/**
 * 小说/漫画阅读器状态
 */
data class ReaderUiState(
  val book: BookItem? = null,
  val chapters: List<ChapterItem> = emptyList(),
  val currentChapterIndex: Int = 0,
  val content: ChapterContent? = null,
  val isLoading: Boolean = false,
  val error: String? = null,
  val verificationUrl: String? = null,
)

/**
 * 书源调试弹窗状态
 */
data class SourceDebugUiState(
  val isRunning: Boolean = false,
  val keyword: String = "",
  val steps: List<SourceDebugStep> = emptyList(),
)

/**
 * 影视全网聚合搜索状态
 */
data class VideoSearchUiState(
  val query: String = "",
  val isSearching: Boolean = false,
  val completedSources: Int = 0,
  val totalSources: Int = 0,
  val results: List<VideoItem> = emptyList(),
  val recentQueries: List<String> = emptyList(),
  val statusHint: String = "",
)

/**
 * 影视详情页状态
 */
data class VideoDetailUiState(
  val item: VideoItem? = null,
  val episodes: List<VideoEpisode> = emptyList(),
  val selectedGroup: String = "",
  val reverseOrder: Boolean = false,
  val isLoading: Boolean = false,
  val error: String? = null,
)

/**
 * Media3 放映室播放器状态
 */
data class VideoPlayerUiState(
  val item: VideoItem? = null,
  val episodes: List<VideoEpisode> = emptyList(),
  val currentEpisodeIndex: Int = 0,
  val streams: List<VideoStreamCandidate> = emptyList(),
  val currentStreamIndex: Int = 0,
  val isResolvingStream: Boolean = false,
  val error: String? = null,
  val resumePositionMs: Long = 0L,
)

/**
 * Tab · 影视放映室（Cinema Archive）聚合状态
 */
data class VideoUiState(
  val sources: List<VideoSource> = emptyList(),
  val repos: List<VideoRepoRecord> = emptyList(),
  val selectedSourceId: String = "",
  val feedMode: VideoFeedMode = VideoFeedMode.POPULAR,
  /** 当前站点的真实分类标签（TVBox `homeContent` / 苹果 CMS `class`，空串代表「推荐/首页」） */
  val feedCategories: List<VideoCategory> = emptyList(),
  val selectedCategoryId: String = "",
  val feedItems: List<VideoItem> = emptyList(),
  val feedStyleType: String = "",
  val feedStyleRatio: Float = 0f,
  /** 文件夹浏览面包屑栈（pair = folderId to folderTitle） */
  val folderStack: List<Pair<String, String>> = emptyList(),
  val isRunningAction: Boolean = false,
  val activeActionDialog: TvBoxActionDialogState? = null,
  /** 是否已具备读写 `/sdcard/TVBox/` 保存网盘扫码登录 Cookie 的存储权限 */
  val hasStoragePermission: Boolean = true,
  val page: Int = 1,
  val hasMore: Boolean = false,
  val isLoadingFeed: Boolean = false,
  val feedError: String? = null,
  val watchlist: List<VideoItem> = emptyList(),
  val history: List<VideoItem> = emptyList(),
  val localVideos: List<VideoItem> = emptyList(),
  val isImporting: Boolean = false,
  val syncingRepoUrl: String? = null,
  val isPrefetchingAll: Boolean = false,
  val prefetchProgress: Pair<Int, Int> = 0 to 0,
  val editingPrefsSource: VideoSource? = null,
  val editingPrefsSchema: List<VideoSourcePreferenceItem> = emptyList(),
  val isLoadingPrefs: Boolean = false,
  val search: VideoSearchUiState = VideoSearchUiState(),
  val detail: VideoDetailUiState = VideoDetailUiState(),
  val player: VideoPlayerUiState = VideoPlayerUiState(),
)

/**
 * 文库单一频道状态（小说与漫画各持独立实例，切频道互不干涉、互不清空）
 */
data class DiscoverChannelState(
  val sourceId: String = "",
  val sourceName: String = "未导入书源",
  val exploreCategories: List<ExploreCategory> = emptyList(),
  val category: String = "",
  val page: Int = 1,
  val isLoading: Boolean = false,
  val error: String? = null,
  val verificationUrl: String? = null,
  val books: List<BookItem> = emptyList(),
  val selectedIndex: Int = 0,
  val hasAttemptedLoad: Boolean = false,
)

/**
 * 书源管理界面持久记忆状态：点进网页/编辑后返回时 100% 恢复原筛选条件与滚动位置，不再回到原始页。
 */
data class SourceManagerMemoryState(
  val activeTab: Int = 0,
  val filterQuery: String = "",
  val mediaFilter: MediaFilter = MediaFilter.ALL,
  val healthFilterName: String = "ALL",
  val selectedGroup: String = "全部分组",
  val scrollIndex: Int = 0,
  val scrollOffset: Int = 0,
)

/**
 * 全局 UI 状态汇总
 */
data class ArchiveUiState(
  val isInitialized: Boolean = false,

  // 文库（小说与漫画严格双频道独立分治，各自独立记忆书源、分类与书单）
  val discoverChannel: MediaType = MediaType.NOVEL,
  val novelDiscover: DiscoverChannelState = DiscoverChannelState(sourceName = "选择小说书源"),
  val comicDiscover: DiscoverChannelState = DiscoverChannelState(sourceName = "选择漫画书源"),
  val discoverMediaFilter: MediaFilter = MediaFilter.ALL,
  val discoverViewMode: CatalogViewMode = CatalogViewMode.GRID,
  val exploreFeed: ExploreFeedUiState = ExploreFeedUiState(),
  val sourceManagerMemory: SourceManagerMemoryState = SourceManagerMemoryState(),

  val shelfBooks: List<BookItem> = emptyList(),
  val shelfCategory: String = "未分类",
  val shelfMediaFilter: MediaFilter = MediaFilter.ALL,
  val shelfSort: BookSortOption = BookSortOption.RECENT_READ,
  val shelfSelectedIndex: Int = 0,
  val shelfViewMode: CatalogViewMode = CatalogViewMode.GRID,

  val localBooks: List<BookItem> = emptyList(),
  val localCategory: String = "全部书籍",
  val localMediaFilter: MediaFilter = MediaFilter.ALL,
  val localSelectedIndex: Int = 0,
  val localViewMode: CatalogViewMode = CatalogViewMode.LIST,
  val importProgress: LocalImportProgress = LocalImportProgress(),

  val historyBooks: List<BookItem> = emptyList(),

  val bookSources: List<LegadoBookSource> = emptyList(),
  val subscriptions: List<SourceSubscription> = emptyList(),
  val sourceCheckResults: Map<String, SourceCheckResult> = emptyMap(),
  val isCheckingSources: Boolean = false,
  val checkedSourceProgress: Pair<Int, Int> = 0 to 0,
  val importingSubscriptionId: String? = null,
  val isImportingUrl: Boolean = false,
  val sourceDebug: SourceDebugUiState = SourceDebugUiState(),

  val settings: ArchiveSettings = ArchiveSettings(),
  val search: SearchUiState = SearchUiState(),
  val detail: DetailUiState = DetailUiState(),
  val reader: ReaderUiState = ReaderUiState(),
  val video: VideoUiState = VideoUiState(),
  val toastMessage: String? = null,
)

class ArchiveViewModel(application: Application) : AndroidViewModel(application) {

  private val repository = ArchiveRepository(application.applicationContext)
  private val engine = BookSourceEngine(appContext = application.applicationContext)
  private val videoEngine: VideoSourceEngine by lazy {
    VideoSourceEngine(
      appContext = application.applicationContext,
      onPreferenceUpdated = { srcId, key, value ->
        updateVideoSourcePreference(srcId, key, value, silent = true)
      },
    )
  }

  fun videoHttpClient() = videoEngine.httpClient

  private val _uiState = MutableStateFlow(ArchiveUiState())
  val uiState: StateFlow<ArchiveUiState> = _uiState.asStateFlow()

  // 保存原始搜索结果，支持切换匹配模式/排序/聚合时秒级重排而不重复发网请求
  private var rawSearchResults: List<BookItem> = emptyList()

  // 缓存已解析的书源发现分类，确保 255+ 书源在「书源广场」展开/滚动时零卡顿
  private val exploreCategoryCache = LinkedHashMap<String, List<ExploreCategory>>()

  /** 按作品 LRU 缓存全网换源进度与结果（上限 24 本）：退出弹窗/切源/返回不丢失、不重搜 */
  private data class AltSearchCacheEntry(
    val bookKey: String,
    val queryUsed: String,
    val relaxed: Boolean,
    val byAuthor: Boolean,
    val results: List<BookItem>,
    val completed: Int,
    val total: Int,
    val isRunning: Boolean,
    val isFinished: Boolean,
  )

  private val altSearchCache = object : LinkedHashMap<String, AltSearchCacheEntry>(24, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AltSearchCacheEntry>?): Boolean = size > 24
  }
  @Volatile
  private var activeAltBookKey: String? = null

  private fun altCacheKey(book: BookItem): String {
    val titleKey = SearchRelevance.normalizeCoreTitle(book.title).ifBlank { SearchRelevance.normalize(book.title) }
    val authorKey = SearchRelevance.normalize(SearchRelevance.sanitizeAuthor(book.author))
    return "${book.mediaType.codePrefix}|$titleKey|$authorKey"
  }

  private fun sourcePrioritySets(): Pair<Set<String>, Set<String>> {
    val checks = _uiState.value.sourceCheckResults
    val priority = checks.filterValues { it.verifiedToc }.keys
    val deprioritize = checks.filterValues { it.state == SourceHealthState.FAILED }.keys
    return priority to deprioritize
  }

  // 兜底协程异常守卫：确保任何第三方书源异常/内存告警都不会导致整个 App 闪退
  private val safeCoroutineHandler = CoroutineExceptionHandler { _, throwable ->
    if (throwable is CancellationException) return@CoroutineExceptionHandler
    val msg = if (throwable is OutOfMemoryError) "部分书源页面过大，已自动保护性跳过"
    else "操作受限：${throwable.message?.take(48) ?: "网络或规则异常"}"
    showToast(msg)
  }

  private val ttsController = NovelTtsController(
    appContext = application.applicationContext,
    scope = viewModelScope,
    onChapterFinished = { onTtsChapterFinished() },
  )
  val ttsState: StateFlow<TtsUiState> = ttsController.state

  private var searchJob: Job? = null
  private var recomputeJob: Job? = null
  private var altSearchJob: Job? = null
  private var detailJob: Job? = null
  private var novelDiscoverJob: Job? = null
  private var comicDiscoverJob: Job? = null
  private var exploreFeedJob: Job? = null
  private var readerJob: Job? = null
  private var checkJob: Job? = null
  private var debugJob: Job? = null
  private var toastJob: Job? = null
  private var videoFeedJob: Job? = null
  private var videoSearchJob: Job? = null
  private var videoDetailJob: Job? = null
  private var videoStreamJob: Job? = null
  private var videoPrefetchJob: Job? = null
  private var lastVideoProgressSaveMs: Long = 0L

  init {
    viewModelScope.launch(safeCoroutineHandler) {
      val shelf = repository.loadShelfBooks()
      val local = repository.loadLocalBooks()
      val history = repository.loadHistoryBooks()
      val sources = repository.loadBookSources()
      val subs = repository.loadSourceSubscriptions()
      val settings = repository.loadSettings()
      val vSources = repository.loadVideoSources().map { src ->
        if (src.kind == VideoSourceKind.MANGAYOMI_JS) {
          src.copy(hasCachedCode = src.hasCachedCode || videoEngine.hasCachedExtensionCode(src.id))
        } else src
      }
      val vRepos = repository.loadVideoRepos()
      val vWatch = repository.loadVideoWatchlist()
      val vHist = repository.loadVideoHistory()
      val vLocal = repository.loadLocalVideos()

      // ★ 原生崩溃熔断自检：若上次加载某 TVBox Spider JAR 发生原生闪退，立即熔断并清除 lastVideoSourceId，彻底杜绝“启动即闪退死循环”！
      val crashedJarKey = videoEngine.consumePendingNativeCrashGuard()
      val safeSettings = if (crashedJarKey != null) {
        settings.copy(lastVideoSourceId = "").also { repository.saveSettings(it) }
      } else settings

      ttsController.configureDefaults(
        rate = safeSettings.ttsSpeechRate,
        pitch = safeSettings.ttsPitch,
        autoNext = safeSettings.ttsAutoNextChapter,
      )

      // ★ 独立恢复「文库 · 小说」与「文库 · 漫画」各自上次选择的真实书源（互不干涉、互不清空）
      val exploreReadySources = sources.filter { it.enabled && it.supportsExplore }
      val novelExploreSources = exploreReadySources.filter { it.mediaType == MediaType.NOVEL }
      val comicExploreSources = exploreReadySources.filter { it.mediaType == MediaType.COMIC }

      val legacyId = safeSettings.lastDiscoverSourceId
      val legacyCat = safeSettings.lastDiscoverCategory
      val legacySource = exploreReadySources.firstOrNull { it.bookSourceUrl == legacyId }

      val savedNovelId = safeSettings.lastDiscoverNovelSourceId.ifBlank {
        if (legacySource?.mediaType == MediaType.NOVEL) legacyId else ""
      }
      val savedNovelCatName = safeSettings.lastDiscoverNovelCategory.ifBlank {
        if (legacySource?.mediaType == MediaType.NOVEL) legacyCat else ""
      }
      val savedNovelSource = novelExploreSources.firstOrNull { it.bookSourceUrl == savedNovelId }
        ?: novelExploreSources.firstOrNull()
      val savedNovelCategories = savedNovelSource?.let { getExploreCategoriesCached(it) }.orEmpty()
      val savedNovelCatObj = savedNovelSource?.let {
        savedNovelCategories.firstOrNull { !it.isHeader && it.url.isNotBlank() && it.title == savedNovelCatName }
          ?: savedNovelCategories.firstOrNull { !it.isHeader && it.url.isNotBlank() }
      }

      val savedComicId = safeSettings.lastDiscoverComicSourceId.ifBlank {
        if (legacySource?.mediaType == MediaType.COMIC) legacyId else ""
      }
      val savedComicCatName = safeSettings.lastDiscoverComicCategory.ifBlank {
        if (legacySource?.mediaType == MediaType.COMIC) legacyCat else ""
      }
      val savedComicSource = comicExploreSources.firstOrNull { it.bookSourceUrl == savedComicId }
        ?: comicExploreSources.firstOrNull()
      val savedComicCategories = savedComicSource?.let { getExploreCategoriesCached(it) }.orEmpty()
      val savedComicCatObj = savedComicSource?.let {
        savedComicCategories.firstOrNull { !it.isHeader && it.url.isNotBlank() && it.title == savedComicCatName }
          ?: savedComicCategories.firstOrNull { !it.isHeader && it.url.isNotBlank() }
      }

      val initialChannel = if (safeSettings.lastDiscoverChannel == MediaType.COMIC.name && savedComicSource != null) {
        MediaType.COMIC
      } else {
        MediaType.NOVEL
      }

      // ★ 恢复上次选中的真实片源（冷启动时绝不自动运行第三方 TVBox Spider JAR，切入「放映室」Tab 后才按需安全懒加载！）
      val savedVideoSrc = vSources.firstOrNull {
        it.id == safeSettings.lastVideoSourceId && it.enabled && it.isSupportedRuntime
      } ?: vSources.firstOrNull { it.enabled && it.isSupportedRuntime && it.kind != VideoSourceKind.M3U_PLAYLIST }
        ?: vSources.firstOrNull { it.enabled && it.isSupportedRuntime }

      _uiState.update {
        it.copy(
          isInitialized = true,
          discoverChannel = initialChannel,
          novelDiscover = DiscoverChannelState(
            sourceId = savedNovelSource?.bookSourceUrl.orEmpty(),
            sourceName = savedNovelSource?.bookSourceName ?: "未导入小说书源",
            exploreCategories = savedNovelCategories,
            category = savedNovelCatObj?.title.orEmpty(),
            books = emptyList(),
          ),
          comicDiscover = DiscoverChannelState(
            sourceId = savedComicSource?.bookSourceUrl.orEmpty(),
            sourceName = savedComicSource?.bookSourceName ?: "未导入漫画书源",
            exploreCategories = savedComicCategories,
            category = savedComicCatObj?.title.orEmpty(),
            books = emptyList(),
          ),
          shelfBooks = shelf,
          localBooks = local,
          localSelectedIndex = (local.size - 1).coerceAtLeast(0),
          historyBooks = history,
          bookSources = sources,
          subscriptions = subs,
          settings = safeSettings,
          search = it.search.copy(recentQueries = safeSettings.bookSearchHistory),
          video = it.video.copy(
            sources = vSources,
            repos = vRepos,
            selectedSourceId = savedVideoSrc?.id.orEmpty(),
            watchlist = vWatch,
            history = vHist,
            localVideos = vLocal,
            feedItems = emptyList(),
            search = it.video.search.copy(recentQueries = safeSettings.videoSearchHistory),
          ),
        )
      }

      if (crashedJarKey != null) {
        showToast("上次加载的影视插件触发系统兼容异常，已自动保护跳过，可安全切换其他站点")
      }
      if (initialChannel == MediaType.COMIC && savedComicSource != null && savedComicCatObj != null) {
        loadDiscoverExplorePage(MediaType.COMIC, savedComicSource, savedComicCatObj, page = 1, append = false)
      } else if (savedNovelSource != null && savedNovelCatObj != null) {
        loadDiscoverExplorePage(MediaType.NOVEL, savedNovelSource, savedNovelCatObj, page = 1, append = false)
      }
    }
  }

  override fun onCleared() {
    ttsController.release()
    runCatching { videoEngine.release() }
    super.onCleared()
  }

  /** 同步用户在可见 WebView 中手动登录/验证后写入的 Cookie，并立即清除旧的失效标记、触发复测 */
  fun syncWebViewCookies(vararg urls: String, sourceUrl: String? = null): Boolean {
    val ok = engine.syncWebViewCookies(*urls)
    if (!sourceUrl.isNullOrBlank()) {
      val src = _uiState.value.bookSources.firstOrNull { it.bookSourceUrl == sourceUrl }
      _uiState.update { s ->
        val updatedChecks = s.sourceCheckResults + (
          sourceUrl to SourceCheckResult(
            sourceUrl = sourceUrl,
            state = SourceHealthState.OK,
            latencyMs = 0L,
            message = if (ok) "已同步 Cookie · 可用" else "已验证 · 待刷新",
            verifiedToc = s.sourceCheckResults[sourceUrl]?.verifiedToc ?: false,
          )
          )
        s.copy(sourceCheckResults = updatedChecks)
      }
      if (src != null) {
        checkSingleSource(src)
      }
    }
    showToast(if (ok) "已同步站点 Cookie，正在自动刷新状态…" else "已返回并重试加载…")
    return ok
  }

  /** 当任意书源在实际浏览发现榜单/目录/正文时成功返回内容，自动回写健康态，彻底杜绝「能用却还标失效」 */
  private fun markSourceHealthy(sourceUrl: String, note: String, verifiedToc: Boolean = false) {
    if (sourceUrl.isBlank() || sourceUrl == DISCOVER_BUILTIN_SOURCE_ID || sourceUrl.startsWith("local:")) return
    _uiState.update { s ->
      val prev = s.sourceCheckResults[sourceUrl]
      val next = SourceCheckResult(
        sourceUrl = sourceUrl,
        state = SourceHealthState.OK,
        latencyMs = prev?.latencyMs?.takeIf { it > 0L } ?: 200L,
        message = note,
        verifiedToc = verifiedToc || (prev?.verifiedToc == true),
      )
      s.copy(sourceCheckResults = s.sourceCheckResults + (sourceUrl to next))
    }
  }

  fun getCommentForSource(sourceUrl: String?): String? {
    if (sourceUrl.isNullOrBlank()) return null
    return _uiState.value.bookSources.firstOrNull { it.bookSourceUrl == sourceUrl }?.bookSourceComment?.takeIf { it.isNotBlank() }
  }

  fun clearSiteCookies(url: String) {
    engine.clearCookiesFor(url)
    showToast("已清除该站点本地 Cookie")
  }

  fun getUserAgentForSource(sourceUrl: String?): String? {
    if (sourceUrl.isNullOrBlank()) return null
    val rawHeader = _uiState.value.bookSources.firstOrNull { it.bookSourceUrl == sourceUrl }?.header ?: return null
    return runCatching {
      BookSourceEngine.lenientJson.parseToJsonElement(rawHeader).jsonObject.entries
        .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
        ?.value?.jsonPrimitive?.contentOrNull
    }.getOrNull()
  }

  fun readLastCrashLog(): String? = CrashLogger.readLastCrash(getApplication())

  fun clearLastCrashLog() {
    CrashLogger.clearLastCrash(getApplication())
    showToast("已清空诊断日志")
  }

  fun showToast(message: String) {
    toastJob?.cancel()
    _uiState.update { it.copy(toastMessage = message) }
    toastJob = viewModelScope.launch {
      delay(2600L)
      _uiState.update { it.copy(toastMessage = null) }
    }
  }

  // region 发现页：按所选书源动态加载分类与榜单

  fun getExploreCategoriesCached(source: LegadoBookSource): List<ExploreCategory> {
    val cacheKey = "${source.bookSourceUrl}|${source.exploreUrl.hashCode()}|${source.builtinAdapter.orEmpty()}"
    return synchronized(exploreCategoryCache) {
      exploreCategoryCache.getOrPut(cacheKey) {
        runCatching { engine.parseExploreCategories(source) }.getOrDefault(emptyList())
      }
    }
  }

  fun openExploreCategory(source: LegadoBookSource, category: ExploreCategory) {
    if (category.isHeader && category.url.isBlank()) return
    exploreFeedJob?.cancel()
    _uiState.update {
      it.copy(
        exploreFeed = ExploreFeedUiState(
          source = source,
          category = category,
          books = emptyList(),
          page = 1,
          isLoading = true,
          hasMore = true,
          error = null,
          verificationUrl = null,
        ),
      )
    }
    loadExploreFeedPage(source, category, page = 1, append = false)
  }

  fun refreshExploreCategory() {
    val f = _uiState.value.exploreFeed
    val src = f.source ?: return
    val cat = f.category ?: return
    loadExploreFeedPage(src, cat, page = 1, append = false)
  }

  fun loadMoreExploreCategory() {
    val f = _uiState.value.exploreFeed
    if (f.isLoading || !f.hasMore) return
    val src = f.source ?: return
    val cat = f.category ?: return
    loadExploreFeedPage(src, cat, page = f.page + 1, append = true)
  }

  private fun loadExploreFeedPage(
    source: LegadoBookSource,
    category: ExploreCategory,
    page: Int,
    append: Boolean,
  ) {
    exploreFeedJob?.cancel()
    _uiState.update {
      it.copy(
        exploreFeed = it.exploreFeed.copy(
          isLoading = true,
          error = if (append) it.exploreFeed.error else null,
          verificationUrl = if (append) it.exploreFeed.verificationUrl else null,
        ),
      )
    }
    exploreFeedJob = viewModelScope.launch(safeCoroutineHandler) {
      val outcome = try {
        Result.success(engine.fetchExploreBooks(source, category, page))
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        Result.failure(t)
      }

      if (outcome.isSuccess) {
        val fetched = outcome.getOrThrow()
        if (fetched.isNotEmpty()) {
          markSourceHealthy(source.bookSourceUrl, "发现可读 · ${fetched.size}本")
        }
        val shelfIds = _uiState.value.shelfBooks.map { it.id }.toSet()
        val synced = fetched.map { it.copy(inShelf = it.id in shelfIds) }
        _uiState.update { s ->
          val prev = if (append) s.exploreFeed.books else emptyList()
          val merged = (prev + synced).distinctBy { "${it.id}|${it.bookUrl}" }
          val addedNew = merged.size > prev.size
          s.copy(
            exploreFeed = s.exploreFeed.copy(
              books = merged,
              page = if (addedNew) page else s.exploreFeed.page,
              isLoading = false,
              hasMore = synced.isNotEmpty() && (!append || addedNew) &&
                source.builtinAdapter != "wikisource" && source.builtinAdapter != "xkcd",
              error = if (merged.isEmpty()) "该分类暂未解析到书籍" else null,
              verificationUrl = null,
            ),
          )
        }
      } else {
        val err = outcome.exceptionOrNull()
        val verifyUrl = (err as? SourceVerificationRequiredException)?.targetUrl
        _uiState.update { s ->
          s.copy(
            exploreFeed = s.exploreFeed.copy(
              isLoading = false,
              hasMore = if (append) false else s.exploreFeed.hasMore,
              error = err?.message?.take(100) ?: "加载失败",
              verificationUrl = verifyUrl,
            ),
          )
        }
      }
    }
  }

  private fun activeDiscoverState(state: ArchiveUiState, channel: MediaType = state.discoverChannel): DiscoverChannelState {
    return if (channel == MediaType.COMIC) state.comicDiscover else state.novelDiscover
  }

  private fun updateDiscoverChannelState(
    channel: MediaType,
    transform: (DiscoverChannelState) -> DiscoverChannelState,
  ) {
    _uiState.update { s ->
      if (channel == MediaType.COMIC) s.copy(comicDiscover = transform(s.comicDiscover))
      else s.copy(novelDiscover = transform(s.novelDiscover))
    }
  }

  fun updateSourceManagerMemory(transform: (SourceManagerMemoryState) -> SourceManagerMemoryState) {
    _uiState.update { s -> s.copy(sourceManagerMemory = transform(s.sourceManagerMemory)) }
  }

  fun checkSourceByUrl(sourceUrl: String?) {
    if (sourceUrl.isNullOrBlank()) return
    val src = _uiState.value.bookSources.firstOrNull { it.bookSourceUrl == sourceUrl } ?: return
    checkSingleSource(src)
  }

  /** 切换文库「小说 / 漫画」独立频道：两频道完全独立保留各自的书源、分类与书单，绝不互相清空 */
  fun selectDiscoverChannel(channel: MediaType) {
    val cur = _uiState.value
    if (cur.discoverChannel != channel) {
      _uiState.update { it.copy(discoverChannel = channel) }
      updateSettings { it.copy(lastDiscoverChannel = channel.name) }
    }
    val chState = activeDiscoverState(_uiState.value, channel)
    if (chState.books.isEmpty() && !chState.isLoading) {
      val candidates = _uiState.value.bookSources.filter { it.enabled && it.supportsExplore && it.mediaType == channel }
      val targetSrc = candidates.firstOrNull { it.bookSourceUrl == chState.sourceId } ?: candidates.firstOrNull()
      if (targetSrc != null) {
        val cats = getExploreCategoriesCached(targetSrc)
        val targetCat = cats.firstOrNull { !it.isHeader && it.url.isNotBlank() && it.title == chState.category }
          ?: cats.firstOrNull { !it.isHeader && it.url.isNotBlank() }
        if (targetCat != null) {
          updateDiscoverChannelState(channel) {
            it.copy(
              sourceId = targetSrc.bookSourceUrl,
              sourceName = targetSrc.bookSourceName,
              exploreCategories = cats,
              category = targetCat.title,
            )
          }
          loadDiscoverExplorePage(channel, targetSrc, targetCat, page = 1, append = false)
        }
      }
    }
  }

  /** 将当前「书源广场」打开的分类书单直接置入对应频道（小说或漫画）的 3D 立体展架，绝不冲掉另一频道 */
  fun sendExploreCategoryTo3DShelf() {
    val f = _uiState.value.exploreFeed
    val src = f.source ?: return
    val cat = f.category ?: return
    if (f.books.isEmpty()) return
    val channel = src.mediaType
    val categories = getExploreCategoriesCached(src)
    _uiState.update { s ->
      val nextChannelState = DiscoverChannelState(
        sourceId = src.bookSourceUrl,
        sourceName = src.bookSourceName,
        exploreCategories = categories,
        category = cat.title,
        page = f.page,
        isLoading = false,
        error = null,
        verificationUrl = null,
        books = f.books,
        selectedIndex = 0,
        hasAttemptedLoad = true,
      )
      if (channel == MediaType.COMIC) {
        s.copy(discoverChannel = channel, comicDiscover = nextChannelState)
      } else {
        s.copy(discoverChannel = channel, novelDiscover = nextChannelState)
      }
    }
    updateSettings {
      if (channel == MediaType.COMIC) {
        it.copy(
          lastDiscoverChannel = channel.name,
          lastDiscoverComicSourceId = src.bookSourceUrl,
          lastDiscoverComicCategory = cat.title,
          lastDiscoverViewTab = "SHELF_3D",
        )
      } else {
        it.copy(
          lastDiscoverChannel = channel.name,
          lastDiscoverSourceId = src.bookSourceUrl,
          lastDiscoverCategory = cat.title,
          lastDiscoverNovelSourceId = src.bookSourceUrl,
          lastDiscoverNovelCategory = cat.title,
          lastDiscoverViewTab = "SHELF_3D",
        )
      }
    }
    showToast("已将「${src.bookSourceName} · ${cat.title}」置入${channel.label}展架")
  }

  fun setDiscoverViewTab(tabName: String) {
    updateSettings { it.copy(lastDiscoverViewTab = tabName) }
  }

  fun selectDiscoverSource(sourceId: String) {
    val source = _uiState.value.bookSources.firstOrNull { it.bookSourceUrl == sourceId } ?: return
    val channel = source.mediaType
    val categories = getExploreCategoriesCached(source)
    val first = categories.firstOrNull { !it.isHeader && it.url.isNotBlank() }
    if (first == null) {
      showToast("「${source.bookSourceName}」未配置有效发现分类")
      return
    }
    _uiState.update { s ->
      val nextCh = DiscoverChannelState(
        sourceId = source.bookSourceUrl,
        sourceName = source.bookSourceName,
        exploreCategories = categories,
        category = first.title,
        page = 1,
        selectedIndex = 0,
        error = null,
        verificationUrl = null,
      )
      if (channel == MediaType.COMIC) {
        s.copy(discoverChannel = channel, comicDiscover = nextCh)
      } else {
        s.copy(discoverChannel = channel, novelDiscover = nextCh)
      }
    }
    updateSettings {
      if (channel == MediaType.COMIC) {
        it.copy(
          lastDiscoverChannel = channel.name,
          lastDiscoverComicSourceId = source.bookSourceUrl,
          lastDiscoverComicCategory = first.title,
        )
      } else {
        it.copy(
          lastDiscoverChannel = channel.name,
          lastDiscoverSourceId = source.bookSourceUrl,
          lastDiscoverCategory = first.title,
          lastDiscoverNovelSourceId = source.bookSourceUrl,
          lastDiscoverNovelCategory = first.title,
        )
      }
    }
    loadDiscoverExplorePage(channel, source, first, page = 1, append = false)
  }

  fun setDiscoverCategory(category: String) {
    val state = _uiState.value
    val channel = state.discoverChannel
    val ch = activeDiscoverState(state, channel)
    val source = state.bookSources.firstOrNull { it.bookSourceUrl == ch.sourceId } ?: return
    val target = ch.exploreCategories.firstOrNull { it.title == category } ?: return
    updateDiscoverChannelState(channel) { it.copy(category = category, page = 1, selectedIndex = 0) }
    updateSettings {
      if (channel == MediaType.COMIC) {
        it.copy(lastDiscoverComicSourceId = source.bookSourceUrl, lastDiscoverComicCategory = category)
      } else {
        it.copy(
          lastDiscoverSourceId = source.bookSourceUrl,
          lastDiscoverCategory = category,
          lastDiscoverNovelSourceId = source.bookSourceUrl,
          lastDiscoverNovelCategory = category,
        )
      }
    }
    loadDiscoverExplorePage(channel, source, target, page = 1, append = false)
  }

  fun refreshDiscoverSource() {
    val state = _uiState.value
    val channel = state.discoverChannel
    val ch = activeDiscoverState(state, channel)
    val source = state.bookSources.firstOrNull { it.bookSourceUrl == ch.sourceId }
      ?: state.bookSources.firstOrNull { it.enabled && it.supportsExplore && it.mediaType == channel }
      ?: return
    val cats = ch.exploreCategories.ifEmpty { getExploreCategoriesCached(source) }
    val target = cats.firstOrNull { it.title == ch.category && !it.isHeader && it.url.isNotBlank() }
      ?: cats.firstOrNull { !it.isHeader && it.url.isNotBlank() } ?: return
    loadDiscoverExplorePage(channel, source, target, page = 1, append = false)
  }

  fun loadMoreDiscoverPage() {
    val state = _uiState.value
    val channel = state.discoverChannel
    val ch = activeDiscoverState(state, channel)
    if (ch.isLoading || ch.sourceId.isBlank()) return
    val source = state.bookSources.firstOrNull { it.bookSourceUrl == ch.sourceId } ?: return
    val target = ch.exploreCategories.firstOrNull { it.title == ch.category } ?: return
    loadDiscoverExplorePage(channel, source, target, page = ch.page + 1, append = true)
  }

  private fun loadDiscoverExplorePage(
    channel: MediaType,
    source: LegadoBookSource,
    category: ExploreCategory,
    page: Int,
    append: Boolean,
  ) {
    if (channel == MediaType.COMIC) comicDiscoverJob?.cancel() else novelDiscoverJob?.cancel()
    updateDiscoverChannelState(channel) {
      it.copy(isLoading = true, error = null, verificationUrl = null, hasAttemptedLoad = true)
    }
    val job = viewModelScope.launch(safeCoroutineHandler) {
      val outcome = try {
        Result.success(engine.fetchExploreBooks(source, category, page))
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        Result.failure(t)
      }
      if (outcome.isSuccess) {
        val fetched = outcome.getOrThrow()
        if (fetched.isNotEmpty()) {
          markSourceHealthy(source.bookSourceUrl, "发现可读 · ${fetched.size}本")
        }
        val shelfIds = _uiState.value.shelfBooks.map { it.id }.toSet()
        val synced = fetched.map { it.copy(inShelf = it.id in shelfIds) }
        updateDiscoverChannelState(channel) { ch ->
          val merged = if (append) (ch.books + synced).distinctBy { it.id } else synced
          ch.copy(
            isLoading = false,
            books = merged,
            page = if (synced.isNotEmpty()) page else ch.page,
            selectedIndex = if (append) ch.selectedIndex else 0,
            error = if (merged.isEmpty()) "该分类暂未解析到书籍，可切换分类或其他${channel.label}书源" else null,
            verificationUrl = null,
          )
        }
        if (append && synced.isEmpty()) showToast("没有更多书籍了")
      } else {
        val err = outcome.exceptionOrNull()
        val verifyUrl = (err as? SourceVerificationRequiredException)?.targetUrl
        updateDiscoverChannelState(channel) { ch ->
          ch.copy(
            isLoading = false,
            error = err?.message?.take(90) ?: "加载失败：网络或规则异常",
            verificationUrl = verifyUrl,
          )
        }
      }
    }
    if (channel == MediaType.COMIC) comicDiscoverJob = job else novelDiscoverJob = job
  }

  fun setDiscoverMediaFilter(filter: MediaFilter) {
    when (filter) {
      MediaFilter.NOVEL -> selectDiscoverChannel(MediaType.NOVEL)
      MediaFilter.COMIC -> selectDiscoverChannel(MediaType.COMIC)
      MediaFilter.ALL -> _uiState.update { it.copy(discoverMediaFilter = filter) }
    }
  }

  fun setDiscoverSelectedIndex(index: Int) {
    val channel = _uiState.value.discoverChannel
    updateDiscoverChannelState(channel) { it.copy(selectedIndex = index) }
  }

  fun toggleDiscoverViewMode() {
    _uiState.update {
      it.copy(
        discoverViewMode = if (it.discoverViewMode == CatalogViewMode.GRID) CatalogViewMode.LIST else CatalogViewMode.GRID,
      )
    }
  }

  // endregion

  // region 书架 / 本地 筛选与排序

  fun setShelfCategory(category: String) {
    _uiState.update { it.copy(shelfCategory = category, shelfSelectedIndex = 0) }
  }

  fun setShelfMediaFilter(filter: MediaFilter) {
    _uiState.update { it.copy(shelfMediaFilter = filter, shelfSelectedIndex = 0) }
  }

  fun setShelfSort(sort: BookSortOption) {
    _uiState.update { it.copy(shelfSort = sort, shelfSelectedIndex = 0) }
  }

  fun setShelfSelectedIndex(index: Int) {
    _uiState.update { it.copy(shelfSelectedIndex = index) }
  }

  fun toggleShelfViewMode() {
    _uiState.update {
      it.copy(
        shelfViewMode = if (it.shelfViewMode == CatalogViewMode.GRID) CatalogViewMode.LIST else CatalogViewMode.GRID,
      )
    }
  }

  fun setLocalCategory(category: String) {
    _uiState.update { it.copy(localCategory = category, localSelectedIndex = 0) }
  }

  fun setLocalMediaFilter(filter: MediaFilter) {
    _uiState.update { it.copy(localMediaFilter = filter, localSelectedIndex = 0) }
  }

  fun setLocalSelectedIndex(index: Int) {
    _uiState.update { it.copy(localSelectedIndex = index) }
  }

  fun toggleLocalViewMode() {
    _uiState.update {
      it.copy(
        localViewMode = if (it.localViewMode == CatalogViewMode.GRID) CatalogViewMode.LIST else CatalogViewMode.GRID,
      )
    }
  }

  fun toggleShelf(book: BookItem) {
    viewModelScope.launch {
      val currentShelf = _uiState.value.shelfBooks
      val exists = currentShelf.any { it.id == book.id }
      val nextShelf = if (exists) {
        currentShelf.filterNot { it.id == book.id }
      } else {
        listOf(book.copy(inShelf = true, addedAt = System.currentTimeMillis())) + currentShelf
      }
      repository.saveShelfBooks(nextShelf)
      val shelfIds = nextShelf.map { it.id }.toSet()
      _uiState.update { state ->
        state.copy(
          shelfBooks = nextShelf,
          shelfSelectedIndex = state.shelfSelectedIndex.coerceIn(0, (nextShelf.size - 1).coerceAtLeast(0)),
          novelDiscover = state.novelDiscover.copy(
            books = state.novelDiscover.books.map { it.copy(inShelf = it.id in shelfIds) },
          ),
          comicDiscover = state.comicDiscover.copy(
            books = state.comicDiscover.books.map { it.copy(inShelf = it.id in shelfIds) },
          ),
          detail = state.detail.copy(
            book = state.detail.book?.let { if (it.id == book.id) it.copy(inShelf = !exists) else it },
          ),
        )
      }
      showToast(if (exists) "已移出书架" else "已加入书架")
    }
  }

  fun removeLocalBook(book: BookItem) {
    viewModelScope.launch {
      val next = _uiState.value.localBooks.filterNot { it.id == book.id }
      repository.saveLocalBooks(next)
      _uiState.update {
        it.copy(
          localBooks = next,
          localSelectedIndex = it.localSelectedIndex.coerceIn(0, (next.size - 1).coerceAtLeast(0)),
        )
      }
      showToast("已移除本地档案「${book.title}」")
    }
  }

  fun importLocalBookUri(uri: Uri) {
    viewModelScope.launch {
      _uiState.update {
        it.copy(importProgress = LocalImportProgress(isImporting = true, message = "正在导入书籍", progress = 0.12f))
      }
      val outcome = runCatching {
        LocalBookImporter.importFromUri(getApplication(), uri) { progress, msg ->
          _uiState.update {
            it.copy(importProgress = LocalImportProgress(isImporting = true, message = msg, progress = progress))
          }
        }
      }
      if (outcome.isSuccess) {
        val imported = outcome.getOrThrow()
        val next = listOf(imported) + _uiState.value.localBooks
        repository.saveLocalBooks(next)
        _uiState.update {
          it.copy(
            localBooks = next,
            localSelectedIndex = 0,
            importProgress = LocalImportProgress(isImporting = true, message = "已归档：${imported.title}", progress = 1f),
          )
        }
        showToast("已导入「${imported.title}」")
        delay(900L)
        _uiState.update { it.copy(importProgress = LocalImportProgress()) }
      } else {
        _uiState.update { it.copy(importProgress = LocalImportProgress()) }
        showToast("导入失败：${outcome.exceptionOrNull()?.message ?: "格式不支持"}")
      }
    }
  }

  // endregion

  // region 全网多源聚合搜索（相关性排序 + 噪音过滤 + 同名聚合 + 节流防卡顿）

  fun updateSearchQuery(query: String) {
    _uiState.update { it.copy(search = it.search.copy(query = query)) }
  }

  fun setSearchMediaFilter(filter: MediaFilter) {
    _uiState.update { it.copy(search = it.search.copy(mediaFilter = filter)) }
    val q = _uiState.value.search.query.trim()
    if (q.isNotEmpty()) executeSearch(q)
  }

  fun setSearchMatchMode(mode: SearchMatchMode) {
    _uiState.update { it.copy(search = it.search.copy(matchMode = mode)) }
    recomputeSearchDisplay()
  }

  fun setSearchSortMode(mode: SearchSortMode) {
    _uiState.update { it.copy(search = it.search.copy(sortMode = mode)) }
    recomputeSearchDisplay()
  }

  fun toggleSearchAggregate() {
    _uiState.update { it.copy(search = it.search.copy(aggregateSameTitle = !it.search.aggregateSameTitle)) }
    recomputeSearchDisplay()
  }

  fun toggleSearchOnlyWithCover() {
    _uiState.update { it.copy(search = it.search.copy(onlyWithCover = !it.search.onlyWithCover)) }
    recomputeSearchDisplay()
  }

  fun setSearchSourceGroup(group: String) {
    _uiState.update { it.copy(search = it.search.copy(selectedSourceGroup = group)) }
    val q = _uiState.value.search.query.trim()
    if (q.isNotEmpty()) executeSearch(q)
  }

  private fun recomputeSearchDisplay() {
    recomputeJob?.cancel()
    val s = _uiState.value.search
    val query = s.query.trim()
    if (query.isEmpty()) return
    val weights = _uiState.value.bookSources.associate { it.bookSourceUrl to it.weight }
    val snapshot = rawSearchResults

    recomputeJob = viewModelScope.launch {
      val (aggregated, noise) = withContext(Dispatchers.Default) {
        val coverFiltered = if (s.onlyWithCover) {
          snapshot.filter { !it.coverUrl.isNullOrBlank() || !it.coverDrawableName.isNullOrBlank() || !it.coverFilePath.isNullOrBlank() }
        } else snapshot
        val agg = SearchRelevance.aggregateAndSort(
          rawBooks = coverFiltered,
          query = query,
          matchMode = s.matchMode,
          sortMode = s.sortMode,
          sourceWeights = weights,
          aggregateSameTitle = s.aggregateSameTitle,
        )
        val keptRaw = agg.sumOf { it.sourceCount }
        agg to (coverFiltered.size - keptRaw).coerceAtLeast(0)
      }
      _uiState.update { st ->
        val sr = st.search
        val hint = buildSearchStatusHint(sr.isSearching, sr.completedSources, sr.totalSources, aggregated.size, noise, sr.aggregateSameTitle)
        st.copy(
          search = sr.copy(
            rawTotalCount = snapshot.size,
            filteredOutNoiseCount = noise,
            aggregatedResults = aggregated,
            statusHint = hint,
          ),
        )
      }
    }
  }

  fun executeSearch(explicitQuery: String? = null) {
    val query = (explicitQuery ?: _uiState.value.search.query).trim()
    if (query.isEmpty()) return
    searchJob?.cancel()
    recomputeJob?.cancel()

    val s = _uiState.value.search
    val mediaFilter = s.mediaFilter
    val groupFilter = s.selectedSourceGroup
    val allSources = _uiState.value.bookSources
    val targetSources = allSources.filter { src ->
      src.enabled &&
        when (mediaFilter) {
          MediaFilter.ALL -> src.bookSourceType == 0 || src.bookSourceType == 2
          MediaFilter.NOVEL -> src.bookSourceType == 0
          MediaFilter.COMIC -> src.bookSourceType == 2
        } &&
        (groupFilter == "全部分组" || src.groupsList.any { it.equals(groupFilter, true) } || src.displayGroup == groupFilter)
    }

    val weights = allSources.associate { it.bookSourceUrl to it.weight }

    val localMatches = _uiState.value.localBooks
      .distinctBy { it.id }
      .filter { book ->
        val matchesType = when (mediaFilter) {
          MediaFilter.ALL -> true
          MediaFilter.NOVEL -> book.mediaType.codePrefix == "NV"
          MediaFilter.COMIC -> book.mediaType.codePrefix == "CM"
        }
        matchesType && SearchRelevance.scoreBook(book, query, SearchMatchMode.SMART) > 0
      }

    rawSearchResults = localMatches
    val initialAgg = SearchRelevance.aggregateAndSort(
      rawBooks = localMatches,
      query = query,
      matchMode = s.matchMode,
      sortMode = s.sortMode,
      sourceWeights = weights,
      aggregateSameTitle = s.aggregateSameTitle,
    )

    val updatedRecents = (listOf(query) + s.recentQueries.filterNot { it == query }).take(20)
    updateSettings { it.copy(bookSearchHistory = updatedRecents) }

    _uiState.update {
      it.copy(
        search = it.search.copy(
          query = query,
          isSearching = targetSources.isNotEmpty(),
          completedSources = 0,
          totalSources = targetSources.size,
          rawTotalCount = localMatches.size,
          filteredOutNoiseCount = 0,
          aggregatedResults = initialAgg,
          recentQueries = updatedRecents,
          statusHint = if (targetSources.isEmpty()) {
            "当前筛选下无已启用书源，请切换分组或前往书源管理启用"
          } else {
            "正在检索 0 / ${targetSources.size} 源…"
          },
        ),
      )
    }

    if (targetSources.isEmpty()) return

    searchJob = viewModelScope.launch(safeCoroutineHandler) {
      val collected = localMatches.toMutableList()
      val seenKeys = collected.map { "${it.sourceId}|${it.bookUrl}|${it.title}" }.toMutableSet()
      var completed = 0
      var lastEmitMs = 0L

      suspend fun flushToUi(final: Boolean) {
        val snap = collected.toList()
        rawSearchResults = snap
        val cur = _uiState.value.search
        val (agg, noise) = withContext(Dispatchers.Default) {
          val filtered = if (cur.onlyWithCover) {
            snap.filter { !it.coverUrl.isNullOrBlank() || !it.coverDrawableName.isNullOrBlank() || !it.coverFilePath.isNullOrBlank() }
          } else snap
          val grouped = SearchRelevance.aggregateAndSort(
            rawBooks = filtered,
            query = query,
            matchMode = cur.matchMode,
            sortMode = cur.sortMode,
            sourceWeights = weights,
            aggregateSameTitle = cur.aggregateSameTitle,
          )
          val kept = grouped.sumOf { it.sourceCount }
          grouped to (filtered.size - kept).coerceAtLeast(0)
        }
        _uiState.update { state ->
          val sr = state.search
          state.copy(
            search = sr.copy(
              isSearching = !final,
              completedSources = completed,
              rawTotalCount = snap.size,
              filteredOutNoiseCount = noise,
              aggregatedResults = agg,
              statusHint = buildSearchStatusHint(!final, completed, targetSources.size, agg.size, noise, sr.aggregateSameTitle),
            ),
          )
        }
      }

      try {
        val (priorityUrls, deprioritizeUrls) = sourcePrioritySets()
        val concurrency = _uiState.value.settings.searchConcurrency.coerceIn(4, 24)
        engine.searchAcrossSources(
          query = query,
          sources = targetSources,
          mediaFilter = mediaFilter,
          maxConcurrency = concurrency,
          perSourceTimeoutMs = 6_000L,
          prioritySourceUrls = priorityUrls,
          deprioritizeSourceUrls = deprioritizeUrls,
        ).collect { event ->
          if (event is SearchEvent.SourceFinished) {
            completed++
            // 严格控制单次搜索内存上限（最多保留 800 条原始记录）
            if (collected.size < 800) {
              event.items.forEach { item ->
                if (collected.size < 800) {
                  val k = "${item.sourceId}|${item.bookUrl}|${item.title}"
                  if (seenKeys.add(k)) collected += item
                }
              }
            }
            val now = System.currentTimeMillis()
            if (now - lastEmitMs >= 260L || completed == targetSources.size) {
              lastEmitMs = now
              flushToUi(final = false)
            }
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        showToast("部分书源检索异常，已保留已获取结果")
      }
      flushToUi(final = true)
    }
  }

  private fun buildSearchStatusHint(
    isSearching: Boolean,
    completed: Int,
    total: Int,
    shownCount: Int,
    noiseCount: Int,
    aggregated: Boolean,
  ): String {
    val unit = if (aggregated) "部作品" else "条"
    val base = if (isSearching) "已检索 $completed / $total 源 · $shownCount $unit"
    else "检索完成 · $shownCount $unit"
    return if (noiseCount > 0) "$base（已过滤 $noiseCount 条无关推荐）" else base
  }

  fun cancelSearch() {
    searchJob?.cancel()
    _uiState.update {
      val s = it.search
      it.copy(search = s.copy(isSearching = false, statusHint = "已停止 · 当前 ${s.aggregatedResults.size} 项"))
    }
  }

  fun removeBookSearchHistory(keyword: String) {
    val updated = _uiState.value.search.recentQueries.filterNot { it == keyword }
    _uiState.update { it.copy(search = it.search.copy(recentQueries = updated)) }
    updateSettings { it.copy(bookSearchHistory = updated) }
  }

  fun clearBookSearchHistory() {
    _uiState.update { it.copy(search = it.search.copy(recentQueries = emptyList())) }
    updateSettings { it.copy(bookSearchHistory = emptyList()) }
    showToast("已清空小说搜索历史")
  }

  fun removeBookHistoryItem(bookId: String) {
    val updated = _uiState.value.historyBooks.filterNot { it.id == bookId }
    _uiState.update { it.copy(historyBooks = updated) }
    viewModelScope.launch(safeCoroutineHandler) { repository.saveHistoryBooks(updated) }
  }

  fun clearBookHistory() {
    _uiState.update { it.copy(historyBooks = emptyList()) }
    viewModelScope.launch(safeCoroutineHandler) { repository.saveHistoryBooks(emptyList()) }
    showToast("已清空阅读历史")
  }

  private fun recordBookBrowseHistory(book: BookItem) {
    val now = System.currentTimeMillis()
    val stamped = book.copy(lastReadAt = now)
    val next = (listOf(stamped) + _uiState.value.historyBooks.filterNot { it.id == book.id }).take(60)
    _uiState.update { it.copy(historyBooks = next) }
    viewModelScope.launch(safeCoroutineHandler) { repository.saveHistoryBooks(next) }
  }

  // endregion

  // region 书籍详情、精准全网换源（防闪退、可取消、同步进度）与目录加载

  fun openBookDetail(
    book: BookItem,
    knownVariants: List<BookItem> = emptyList(),
    preserveShelfFrom: BookItem? = null,
  ) {
    detailJob?.cancel()
    // ★ 不中断后台换源协程，允许退出详情页/切换书源后继续搜索并保留缓存结果

    val shelfHit = _uiState.value.shelfBooks.firstOrNull { it.id == book.id }
    val resolved = (shelfHit ?: book).let { base ->
      val cleanedBase = base.copy(
        author = SearchRelevance.sanitizeAuthor(base.author).ifBlank { base.author },
        description = SearchRelevance.sanitizeRichText(base.description),
      )
      if (preserveShelfFrom != null) {
        cleanedBase.copy(
          inShelf = preserveShelfFrom.inShelf || cleanedBase.inShelf,
          shelfGroup = preserveShelfFrom.shelfGroup,
          lastReadChapterIndex = preserveShelfFrom.lastReadChapterIndex,
          lastReadChapterTitle = preserveShelfFrom.lastReadChapterTitle,
          lastReadAt = preserveShelfFrom.lastReadAt,
        )
      } else cleanedBase
    }

    val cacheKey = altCacheKey(resolved)
    val cachedEntry = synchronized(altSearchCache) { altSearchCache[cacheKey] }
    val mergedAlts = ((cachedEntry?.results.orEmpty()) + knownVariants)
      .filterNot { it.sourceId == resolved.sourceId && it.bookUrl == resolved.bookUrl }
      .distinctBy { "${it.sourceId}|${it.bookUrl}" }

    val runningForThisBook = cachedEntry?.isRunning == true && activeAltBookKey == cacheKey && altSearchJob?.isActive == true

    _uiState.update {
      it.copy(
        detail = DetailUiState(
          book = resolved,
          isLoadingToc = true,
          chapters = emptyList(),
          error = null,
          verificationUrl = null,
          alternativeSources = mergedAlts,
          isSearchingAlternatives = runningForThisBook,
          altCompletedSources = cachedEntry?.completed ?: 0,
          altTotalSources = cachedEntry?.total ?: 0,
          altRelaxedMatch = cachedEntry?.relaxed ?: false,
          altByAuthor = cachedEntry?.byAuthor ?: false,
          swapQueryHint = cachedEntry?.queryUsed?.ifBlank { null } ?: SearchRelevance.bestSwapQuery(resolved.title),
        ),
      )
    }
    recordBookBrowseHistory(resolved)

    detailJob = viewModelScope.launch(safeCoroutineHandler) {
      val outcome = try {
        val pair = when {
          resolved.sourceId == "builtin:showcase" || resolved.sourceId == "local:demo" -> {
            val ch = ShowcaseCatalog.getChapters(resolved)
            resolved.copy(totalChapters = ch.size) to ch
          }
          resolved.isLocal -> {
            val ch = LocalBookImporter.loadLocalToc(resolved)
            resolved.copy(totalChapters = ch.size) to ch
          }
          else -> {
            val src = _uiState.value.bookSources.firstOrNull { it.bookSourceUrl == resolved.sourceId }
              ?: throw IllegalStateException("未找到对应书源（可能已被删除）")
            engine.fetchBookDetailAndToc(resolved, src)
          }
        }
        Result.success(pair)
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        Result.failure(t)
      }
      if (outcome.isSuccess) {
        val (updatedBook, chapters) = outcome.getOrThrow()
        if (chapters.isNotEmpty()) {
          markSourceHealthy(updatedBook.sourceId, "实测可读 · ${chapters.size}章", verifiedToc = true)
        }
        _uiState.update { state ->
          val inShelf = state.shelfBooks.any { it.id == updatedBook.id } || (preserveShelfFrom?.inShelf == true)
          state.copy(
            detail = state.detail.copy(
              book = updatedBook.copy(inShelf = inShelf),
              chapters = chapters,
              isLoadingToc = false,
              error = null,
              verificationUrl = null,
              swapQueryHint = SearchRelevance.bestSwapQuery(updatedBook.title),
            ),
          )
        }
      } else {
        val err = outcome.exceptionOrNull()
        val verifyUrl = (err as? SourceVerificationRequiredException)?.targetUrl
        _uiState.update { state ->
          state.copy(
            detail = state.detail.copy(
              isLoadingToc = false,
              error = err?.message ?: "目录加载失败",
              verificationUrl = verifyUrl,
            ),
          )
        }
      }
    }
  }

  /**
   * 切换书源并自动同步书架绑定与阅读进度。
   */
  fun switchToAlternativeSource(candidate: BookItem, reopenReader: Boolean = false) {
    val current = _uiState.value.detail.book ?: _uiState.value.reader.book
    val existingAlts = _uiState.value.detail.alternativeSources
    val nextVariants = (listOfNotNull(current) + existingAlts)
      .filterNot { it.sourceId == candidate.sourceId && it.bookUrl == candidate.bookUrl }
      .distinctBy { "${it.sourceId}|${it.bookUrl}" }

    // 同步更新 LRU 换源缓存，把旧源一并保留，方便随时切回；绝不中断后台正在进行的换源任务
    if (current != null) {
      val curKey = altCacheKey(current)
      synchronized(altSearchCache) {
        altSearchCache[curKey]?.let { entry ->
          val updatedList = (listOf(current) + entry.results + existingAlts)
            .distinctBy { "${it.sourceId}|${it.bookUrl}" }
          altSearchCache[curKey] = entry.copy(results = updatedList)
        }
      }
    }

    // 若原书已在书架，原地替换为新源并保留章节进度与分组
    if (current != null && _uiState.value.shelfBooks.any { it.id == current.id }) {
      viewModelScope.launch {
        val replaced = candidate.copy(
          inShelf = true,
          shelfGroup = current.shelfGroup,
          addedAt = current.addedAt,
          lastReadAt = current.lastReadAt,
          lastReadChapterIndex = current.lastReadChapterIndex,
          lastReadChapterTitle = current.lastReadChapterTitle,
        )
        val nextShelf = _uiState.value.shelfBooks.map { if (it.id == current.id) replaced else it }
        repository.saveShelfBooks(nextShelf)
        _uiState.update { it.copy(shelfBooks = nextShelf) }
      }
    }

    showToast("已切换至「${candidate.sourceName}」")
    if (reopenReader && current != null) {
      val keepIdx = _uiState.value.reader.currentChapterIndex
      readerJob?.cancel()
      _uiState.update {
        it.copy(
          detail = it.detail.copy(book = candidate, alternativeSources = nextVariants),
          reader = it.reader.copy(book = candidate, isLoading = true, error = null),
        )
      }
      readerJob = viewModelScope.launch {
        val src = _uiState.value.bookSources.firstOrNull { it.bookSourceUrl == candidate.sourceId }
        val tocOutcome = runCatching {
          if (src == null) throw IllegalStateException("书源不存在")
          engine.fetchBookDetailAndToc(candidate, src)
        }
        if (tocOutcome.isSuccess) {
          val (updated, chs) = tocOutcome.getOrThrow()
          if (chs.isEmpty()) {
            _uiState.update { it.copy(reader = it.reader.copy(isLoading = false, error = "该书源目录为空，请换其他源")) }
          } else {
            val safeIdx = keepIdx.coerceIn(0, chs.lastIndex)
            _uiState.update {
              it.copy(
                detail = it.detail.copy(book = updated, chapters = chs),
                reader = it.reader.copy(book = updated, chapters = chs, currentChapterIndex = safeIdx),
              )
            }
            loadReaderChapter(updated, chs, safeIdx)
          }
        } else {
          _uiState.update {
            it.copy(reader = it.reader.copy(isLoading = false, error = "换源加载失败：${tocOutcome.exceptionOrNull()?.message ?: "超时"}"))
          }
        }
      }
    } else {
      openBookDetail(candidate, knownVariants = nextVariants, preserveShelfFrom = current)
    }
  }

  fun toggleDetailTocOrder() {
    _uiState.update { it.copy(detail = it.detail.copy(reverseOrder = !it.detail.reverseOrder)) }
  }

  fun toggleAltRelaxedMatch(book: BookItem) {
    val next = !_uiState.value.detail.altRelaxedMatch
    _uiState.update { it.copy(detail = it.detail.copy(altRelaxedMatch = next, altByAuthor = false)) }
    searchAlternativeSources(book, relaxedOverride = next, byAuthorOverride = false)
  }

  /** 按作者名搜全网同类源（专治起点/番茄等小说改名导致同书不同名的问题） */
  fun searchAlternativesByAuthor(book: BookItem) {
    if (!SearchRelevance.isMeaningfulAuthor(book.author)) {
      showToast("当前作品缺少有效作者名")
      return
    }
    val next = !_uiState.value.detail.altByAuthor
    _uiState.update { it.copy(detail = it.detail.copy(altByAuthor = next)) }
    searchAlternativeSources(book, byAuthorOverride = next)
  }

  fun setAltCheckAuthor(enabled: Boolean, book: BookItem) {
    val nextSettings = _uiState.value.settings.copy(altCheckAuthor = enabled)
    _uiState.update { it.copy(settings = nextSettings) }
    viewModelScope.launch { repository.saveSettings(nextSettings) }
    searchAlternativeSources(book)
  }

  fun setAltLoadWordCount(enabled: Boolean, book: BookItem) {
    val nextSettings = _uiState.value.settings.copy(altLoadWordCount = enabled)
    _uiState.update { it.copy(settings = nextSettings) }
    viewModelScope.launch { repository.saveSettings(nextSettings) }
    if (enabled && _uiState.value.detail.alternativeSources.isNotEmpty()) {
      enrichAlternativeMetadata(_uiState.value.detail.alternativeSources, loadInfo = true, loadToc = nextSettings.altLoadToc)
    }
  }

  fun setAltLoadInfo(enabled: Boolean, book: BookItem) {
    val nextSettings = _uiState.value.settings.copy(altLoadInfo = enabled)
    _uiState.update { it.copy(settings = nextSettings) }
    viewModelScope.launch { repository.saveSettings(nextSettings) }
    if (enabled && _uiState.value.detail.alternativeSources.isNotEmpty()) {
      enrichAlternativeMetadata(_uiState.value.detail.alternativeSources, loadInfo = true, loadToc = nextSettings.altLoadToc)
    }
  }

  fun setAltLoadToc(enabled: Boolean, book: BookItem) {
    val nextSettings = _uiState.value.settings.copy(altLoadToc = enabled)
    _uiState.update { it.copy(settings = nextSettings) }
    viewModelScope.launch { repository.saveSettings(nextSettings) }
    if (enabled && _uiState.value.detail.alternativeSources.isNotEmpty()) {
      enrichAlternativeMetadata(_uiState.value.detail.alternativeSources, loadInfo = nextSettings.altLoadInfo || nextSettings.altLoadWordCount, loadToc = true)
    }
  }

  fun setAltGroupFilter(group: String, book: BookItem) {
    _uiState.update { it.copy(detail = it.detail.copy(altGroupFilter = group)) }
    searchAlternativeSources(book, groupOverride = group)
  }

  /** 对标 Legado 换源列表的 👍 / 👎：调整书源权重并立即重新排序 */
  fun adjustBookSourceWeight(sourceUrl: String, delta: Int) {
    val updated = _uiState.value.bookSources.map { src ->
      if (src.bookSourceUrl == sourceUrl) {
        val nextW = (src.weight + delta).coerceIn(-20, 100)
        src.copy(weight = nextW)
      } else src
    }
    val weightMap = updated.associate { it.bookSourceUrl to it.weight }
    _uiState.update { st ->
      val sortedAlts = st.detail.alternativeSources.sortedByDescending { weightMap[it.sourceId] ?: 0 }
      st.copy(
        bookSources = updated,
        detail = st.detail.copy(alternativeSources = sortedAlts),
      )
    }
    viewModelScope.launch { repository.saveBookSources(updated) }
    showToast(if (delta > 0) "已置顶加权该书源" else "已降权该书源")
  }

  /** 在换源界面快捷停用某个不可用书源，并立刻从候选列表中移除 */
  fun disableSourceFromAlternative(sourceUrl: String) {
    val updated = _uiState.value.bookSources.map { src ->
      if (src.bookSourceUrl == sourceUrl) src.copy(enabled = false) else src
    }
    _uiState.update { st ->
      st.copy(
        bookSources = updated,
        detail = st.detail.copy(
          alternativeSources = st.detail.alternativeSources.filterNot { it.sourceId == sourceUrl },
        ),
      )
    }
    viewModelScope.launch { repository.saveBookSources(updated) }
    showToast("已停用该书源")
  }

  private fun enrichAlternativeMetadata(
    candidates: List<BookItem>,
    loadInfo: Boolean,
    loadToc: Boolean,
  ) {
    if (!loadInfo && !loadToc) return
    val targets = candidates.take(24)
    val sourceMap = _uiState.value.bookSources.associateBy { it.bookSourceUrl }
    viewModelScope.launch(safeCoroutineHandler + kotlinx.coroutines.Dispatchers.IO) {
      val sem = kotlinx.coroutines.sync.Semaphore(4)
      kotlinx.coroutines.coroutineScope {
        targets.forEach { cand ->
          val src = sourceMap[cand.sourceId] ?: return@forEach
          val itemKey = "${cand.sourceId}|${cand.bookUrl}"
          launch {
            sem.acquire()
            try {
              var updatedCand = cand
              var chapCount: Int? = null
              var wordHint = cand.wordCount
              if (loadToc || loadInfo) {
                val tocPair = kotlinx.coroutines.withTimeoutOrNull(4_500L) {
                  engine.fetchBookDetailAndToc(cand, src)
                }
                if (tocPair != null) {
                  val (fetchedBook, chapters) = tocPair
                  updatedCand = fetchedBook
                  if (updatedCand.wordCount.isNotBlank()) wordHint = updatedCand.wordCount
                  if (chapters.isNotEmpty()) {
                    chapCount = chapters.size
                    if (updatedCand.latestChapter.isBlank()) {
                      updatedCand = updatedCand.copy(latestChapter = chapters.last().title)
                    }
                  }
                }
              }
              _uiState.update { st ->
                val newAlts = st.detail.alternativeSources.map {
                  if (it.sourceId == cand.sourceId && it.bookUrl == cand.bookUrl) updatedCand else it
                }
                val newCounts = if (chapCount != null) st.detail.altChapterCounts + (itemKey to chapCount) else st.detail.altChapterCounts
                val newWords = if (wordHint.isNotBlank()) st.detail.altWordCounts + (itemKey to wordHint) else st.detail.altWordCounts
                st.copy(
                  detail = st.detail.copy(
                    alternativeSources = newAlts,
                    altChapterCounts = newCounts,
                    altWordCounts = newWords,
                  ),
                )
              }
            } catch (_: Throwable) {
            } finally {
              sem.release()
            }
          }
        }
      }
    }
  }

  /**
   * 打开换源弹窗时调用：
   * - 若该作品正在后台搜索中，直接续看实时进度（绝不重启）
   * - 若该作品已搜完或已有缓存结果，0ms 秒出缓存
   * - 仅在首次打开（无缓存记录）时自动启动全网换源
   */
  fun ensureAlternativeSources(book: BookItem) {
    val key = altCacheKey(book)
    val cached = synchronized(altSearchCache) { altSearchCache[key] }
    val isActivelyRunning = cached?.isRunning == true && activeAltBookKey == key && altSearchJob?.isActive == true
    if (cached != null && (isActivelyRunning || cached.isFinished || cached.completed > 0)) {
      val visible = cached.results
        .filterNot { it.sourceId == book.sourceId && it.bookUrl == book.bookUrl }
        .distinctBy { "${it.sourceId}|${it.bookUrl}" }
      _uiState.update { st ->
        val merged = (visible + st.detail.alternativeSources)
          .filterNot { it.sourceId == book.sourceId && it.bookUrl == book.bookUrl }
          .distinctBy { "${it.sourceId}|${it.bookUrl}" }
        st.copy(
          detail = st.detail.copy(
            alternativeSources = merged,
            isSearchingAlternatives = isActivelyRunning,
            altCompletedSources = cached.completed,
            altTotalSources = cached.total,
            altRelaxedMatch = cached.relaxed,
            altByAuthor = cached.byAuthor,
            swapQueryHint = cached.queryUsed,
          ),
        )
      }
      return
    }
    searchAlternativeSources(book)
  }

  private fun scoreAuthorAlternative(target: BookItem, candidate: BookItem): Int {
    val targetAuthor = SearchRelevance.normalize(SearchRelevance.sanitizeAuthor(target.author))
    val candAuthor = SearchRelevance.normalize(SearchRelevance.sanitizeAuthor(candidate.author))
    if (targetAuthor.isEmpty() || candAuthor.isEmpty()) return 0
    val titleScore = SearchRelevance.matchAlternativeScore(target, candidate, relaxed = true)
    return when {
      candAuthor == targetAuthor && titleScore > 0 -> 1400 + titleScore
      candAuthor == targetAuthor -> 920
      targetAuthor.length >= 2 && (candAuthor.contains(targetAuthor) || targetAuthor.contains(candAuthor)) -> 680
      else -> 0
    }
  }

  /**
   * 高速后台持续全网换源：
   * - 默认 16 线程并发（可在「我的」页调为 8 / 16 / 24），单源超时 5.5s，优先调度已校验可读源与快源
   * - 支持「精准同名 / 放宽匹配 / 按作者搜（应对改名书）」三种模式
   * - 实时写入 LRU 缓存；关闭弹窗、切换书源或返回上一页后继续在后台跑完并保留结果
   */
  fun searchAlternativeSources(
    book: BookItem,
    relaxedOverride: Boolean? = null,
    byAuthorOverride: Boolean? = null,
    groupOverride: String? = null,
  ) {
    altSearchJob?.cancel()
    val settings = _uiState.value.settings
    val checkAuthor = settings.altCheckAuthor
    val relaxed = relaxedOverride ?: _uiState.value.detail.altRelaxedMatch
    val byAuthor = (byAuthorOverride ?: _uiState.value.detail.altByAuthor) && SearchRelevance.isMeaningfulAuthor(book.author)
    val groupFilter = groupOverride ?: _uiState.value.detail.altGroupFilter
    val cleanAuthor = SearchRelevance.sanitizeAuthor(book.author)
    val cleanTitle = SearchRelevance.bestSwapQuery(book.title)
      .ifBlank { SearchRelevance.sanitizeText(book.title) }
      .ifBlank { book.title }
    val queryUsed = if (byAuthor) cleanAuthor else cleanTitle

    val sources = _uiState.value.bookSources.filter {
      val groupOk = groupFilter == "全部分组" ||
        it.groupsList.any { g -> g.equals(groupFilter, ignoreCase = true) } ||
        it.displayGroup.equals(groupFilter, ignoreCase = true)
      it.enabled && it.bookSourceUrl != book.sourceId && it.mediaType == book.mediaType && groupOk
    }
    if (sources.isEmpty()) {
      showToast(if (groupFilter == "全部分组") "暂无其他已启用的同类书源" else "分组「$groupFilter」暂无其他启用书源")
      return
    }

    fun authorMatchesIfRequired(cand: BookItem): Boolean {
      if (!checkAuthor) return true
      val targetA = SearchRelevance.normalize(SearchRelevance.sanitizeAuthor(book.author))
      if (targetA.isEmpty()) return true
      val candA = SearchRelevance.normalize(SearchRelevance.sanitizeAuthor(cand.author))
      if (candA.isEmpty()) return false
      return candA == targetA || candA.contains(targetA) || targetA.contains(candA)
    }

    val cacheKey = altCacheKey(book)
    activeAltBookKey = cacheKey

    val existing = if (groupFilter == "全部分组") {
      _uiState.value.detail.alternativeSources
        .filter { cand ->
          authorMatchesIfRequired(cand) &&
            (if (byAuthor) scoreAuthorAlternative(book, cand) > 0
            else SearchRelevance.matchAlternativeScore(book, cand, relaxed) > 0)
        }
        .toMutableList()
    } else {
      mutableListOf()
    }
    val seen = existing.map { "${it.sourceId}|${it.bookUrl}" }.toMutableSet()
    val weights = sources.associate { it.bookSourceUrl to it.weight }
    val (priorityUrls, deprioritizeUrls) = sourcePrioritySets()
    val concurrency = _uiState.value.settings.searchConcurrency.coerceIn(4, 24)

    fun saveCache(results: List<BookItem>, completed: Int, isRunning: Boolean, isFinished: Boolean) {
      synchronized(altSearchCache) {
        altSearchCache[cacheKey] = AltSearchCacheEntry(
          bookKey = cacheKey,
          queryUsed = queryUsed,
          relaxed = relaxed,
          byAuthor = byAuthor,
          results = results,
          completed = completed,
          total = sources.size,
          isRunning = isRunning,
          isFinished = isFinished,
        )
      }
    }

    fun syncDetailIfViewing(results: List<BookItem>, completed: Int, isRunning: Boolean) {
      _uiState.update { state ->
        val curBook = state.detail.book ?: return@update state
        if (altCacheKey(curBook) != cacheKey) return@update state
        val visible = results.filterNot { it.sourceId == curBook.sourceId && it.bookUrl == curBook.bookUrl }
        state.copy(
          detail = state.detail.copy(
            isSearchingAlternatives = isRunning,
            altCompletedSources = completed,
            altTotalSources = sources.size,
            altRelaxedMatch = relaxed,
            altByAuthor = byAuthor,
            alternativeSources = visible,
            swapQueryHint = queryUsed,
          ),
        )
      }
    }

    saveCache(existing.toList(), completed = 0, isRunning = true, isFinished = false)
    syncDetailIfViewing(existing.toList(), completed = 0, isRunning = true)

    altSearchJob = viewModelScope.launch(safeCoroutineHandler) {
      val scoredMap = LinkedHashMap<String, Pair<BookItem, Int>>()
      // 将当前原书源以低优先占位写入缓存池（查看原书时自动过滤，切到新源后可随时切回且不被后台刷新冲掉）
      val selfKey = "${book.sourceId}|${book.bookUrl}"
      seen.add(selfKey)
      scoredMap[selfKey] = book to 500
      existing.forEach { b ->
        val k = "${b.sourceId}|${b.bookUrl}"
        val sc = if (byAuthor) scoreAuthorAlternative(book, b) else SearchRelevance.matchAlternativeScore(book, b, relaxed)
        scoredMap[k] = b to sc
      }
      var completed = 0
      var lastEmitMs = 0L

      fun sortedSnapshot(): List<BookItem> = scoredMap.values
        .sortedWith(
          compareByDescending<Pair<BookItem, Int>> { it.second }
            .thenByDescending { it.first.latestChapter.isNotBlank() }
            .thenByDescending { weights[it.first.sourceId] ?: 0 },
        )
        .map { it.first }
        .take(150)

      try {
        engine.searchAcrossSources(
          query = queryUsed,
          sources = sources,
          mediaFilter = if (book.mediaType.codePrefix == "CM") MediaFilter.COMIC else MediaFilter.NOVEL,
          maxConcurrency = concurrency,
          perSourceTimeoutMs = 5_500L,
          prioritySourceUrls = priorityUrls,
          deprioritizeSourceUrls = deprioritizeUrls,
        ).collect { event ->
          if (event is SearchEvent.SourceFinished) {
            completed++
            if (byAuthor) {
              event.items
                .filter { authorMatchesIfRequired(it) }
                .map { cand -> cand to scoreAuthorAlternative(book, cand) }
                .filter { it.second > 0 }
                .sortedByDescending { it.second }
                .take(4)
                .forEach { hit ->
                  val k = "${hit.first.sourceId}|${hit.first.bookUrl}"
                  if (seen.add(k)) scoredMap[k] = hit
                }
            } else {
              val bestMatch = event.items
                .filter { authorMatchesIfRequired(it) }
                .map { cand -> cand to SearchRelevance.matchAlternativeScore(book, cand, relaxed) }
                .filter { it.second > 0 }
                .maxByOrNull { it.second }
              if (bestMatch != null) {
                val k = "${bestMatch.first.sourceId}|${bestMatch.first.bookUrl}"
                if (seen.add(k)) {
                  scoredMap[k] = bestMatch
                }
              }
            }
            val now = System.currentTimeMillis()
            if (now - lastEmitMs >= 260L || completed == sources.size) {
              lastEmitMs = now
              val snap = sortedSnapshot()
              saveCache(snap, completed, isRunning = true, isFinished = false)
              syncDetailIfViewing(snap, completed, isRunning = true)
            }
          }
        }
      } catch (ce: CancellationException) {
        val partial = sortedSnapshot()
        saveCache(partial, completed, isRunning = false, isFinished = false)
        syncDetailIfViewing(partial, completed, isRunning = false)
        throw ce
      } catch (_: Throwable) {
        showToast("部分书源换源超时，已保留命中结果")
      }
      val finalSnap = sortedSnapshot()
      saveCache(finalSnap, completed, isRunning = false, isFinished = true)
      if (activeAltBookKey == cacheKey) activeAltBookKey = null
      syncDetailIfViewing(finalSnap, completed, isRunning = false)
      // 若用户勾选了「加载详情页 / 加载字数 / 加载目录」，自动后台并发补齐元数据
      val latestCfg = _uiState.value.settings
      if (latestCfg.altLoadInfo || latestCfg.altLoadWordCount || latestCfg.altLoadToc) {
        val visibleFinal = finalSnap.filterNot { it.sourceId == book.sourceId && it.bookUrl == book.bookUrl }
        enrichAlternativeMetadata(
          candidates = visibleFinal,
          loadInfo = latestCfg.altLoadInfo || latestCfg.altLoadWordCount,
          loadToc = latestCfg.altLoadToc,
        )
      }
    }
  }

  fun cancelAlternativeSearch() {
    altSearchJob?.cancel()
    activeAltBookKey?.let { key ->
      synchronized(altSearchCache) {
        altSearchCache[key]?.let { altSearchCache[key] = it.copy(isRunning = false) }
      }
    }
    activeAltBookKey = null
    _uiState.update { it.copy(detail = it.detail.copy(isSearchingAlternatives = false)) }
  }

  // endregion

  // region 阅读器（小说 & 漫画）

  fun openReader(book: BookItem, chapters: List<ChapterItem>, chapterIndex: Int) {
    readerJob?.cancel()
    val safeIndex = chapterIndex.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
    val targetChapter = chapters.getOrNull(safeIndex)
    _uiState.update {
      it.copy(
        reader = ReaderUiState(
          book = book,
          chapters = chapters,
          currentChapterIndex = safeIndex,
          content = null,
          isLoading = true,
          error = null,
        ),
      )
    }
    if (targetChapter == null) {
      _uiState.update { it.copy(reader = it.reader.copy(isLoading = false, error = "暂无可读章节")) }
      return
    }
    loadReaderChapter(book, chapters, safeIndex)
  }

  fun selectReaderChapter(index: Int) {
    val r = _uiState.value.reader
    val book = r.book ?: return
    if (index !in r.chapters.indices) return
    readerJob?.cancel()
    _uiState.update {
      it.copy(reader = it.reader.copy(currentChapterIndex = index, isLoading = true, error = null))
    }
    loadReaderChapter(book, r.chapters, index)
  }

  private fun loadReaderChapter(book: BookItem, chapters: List<ChapterItem>, index: Int) {
    val chapter = chapters[index]
    readerJob = viewModelScope.launch(safeCoroutineHandler) {
      val outcome = try {
        val loaded = when {
          book.sourceId == "builtin:showcase" || book.sourceId == "local:demo" ->
            ShowcaseCatalog.getChapterContent(book, chapter)
          book.isLocal ->
            LocalBookImporter.loadLocalChapter(book, chapter)
          else -> {
            val src = _uiState.value.bookSources.firstOrNull { it.bookSourceUrl == book.sourceId }
              ?: throw IllegalStateException("书源不存在")
            engine.fetchChapterContent(book, chapter, src)
          }
        }
        Result.success(loaded)
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        Result.failure(t)
      }

      if (outcome.isSuccess) {
        val content = outcome.getOrThrow()
        val now = System.currentTimeMillis()
        val updatedBook = book.copy(
          lastReadAt = now,
          lastReadChapterIndex = index,
          lastReadChapterTitle = chapter.title,
          totalChapters = chapters.size,
        )
        val nextShelf = _uiState.value.shelfBooks.map {
          if (it.id == book.id) updatedBook.copy(inShelf = true, shelfGroup = it.shelfGroup) else it
        }
        val nextHistory = (listOf(updatedBook) + _uiState.value.historyBooks.filterNot { it.id == book.id }).take(40)
        repository.saveShelfBooks(nextShelf)
        repository.saveHistoryBooks(nextHistory)

        _uiState.update { state ->
          state.copy(
            shelfBooks = nextShelf,
            historyBooks = nextHistory,
            reader = state.reader.copy(
              book = updatedBook,
              content = content,
              isLoading = false,
              error = null,
              verificationUrl = null,
            ),
          )
        }
        if (book.mediaType == MediaType.NOVEL) {
          ttsController.bindChapter(
            newParagraphs = content.paragraphs,
            autoStartIfActive = ttsController.state.value.isActive,
          )
        }
      } else {
        val err = outcome.exceptionOrNull()
        val verifyUrl = (err as? SourceVerificationRequiredException)?.targetUrl
        _uiState.update { state ->
          state.copy(
            reader = state.reader.copy(
              isLoading = false,
              error = err?.message ?: "正文加载失败，可点击右上角换源",
              verificationUrl = verifyUrl,
            ),
          )
        }
        if (ttsController.state.value.isPlaying) {
          ttsController.pause()
        }
      }
    }
  }

  // region TTS 语音朗读控制

  private fun onTtsChapterFinished() {
    val r = _uiState.value.reader
    if (r.currentChapterIndex + 1 < r.chapters.size) {
      selectReaderChapter(r.currentChapterIndex + 1)
    } else {
      ttsController.pause()
      showToast("已朗读至最后一章")
    }
  }

  fun startOrResumeTts(fromIndex: Int? = null) {
    val paras = _uiState.value.reader.content?.paragraphs.orEmpty()
    ttsController.startOrResume(paras, fromIndex)
  }

  fun toggleTtsPlayPause() {
    val paras = _uiState.value.reader.content?.paragraphs.orEmpty()
    ttsController.togglePlayPause(paras)
  }

  fun stopTts() = ttsController.stopAndClose()
  fun ttsPreviousParagraph() = ttsController.previousParagraph()
  fun ttsNextParagraph() = ttsController.nextParagraph()
  fun ttsJumpToParagraph(index: Int) = ttsController.jumpToParagraph(index)
  fun selectTtsVoice(voiceId: String) = ttsController.selectVoice(voiceId)
  fun setTtsSleepTimer(minutes: Int) = ttsController.setSleepTimerMinutes(minutes)

  fun setTtsSpeechRate(rate: Float) {
    val clamped = rate.coerceIn(0.6f, 2.2f)
    ttsController.setSpeechRate(clamped)
    updateSettings { it.copy(ttsSpeechRate = clamped) }
  }

  fun setTtsPitch(pitch: Float) {
    val clamped = pitch.coerceIn(0.7f, 1.4f)
    ttsController.setPitch(clamped)
    updateSettings { it.copy(ttsPitch = clamped) }
  }

  fun setTtsAutoNextChapter(enabled: Boolean) {
    ttsController.setAutoNextChapter(enabled)
    updateSettings { it.copy(ttsAutoNextChapter = enabled) }
  }

  // endregion

  // endregion

  // region 书源管理、可视化编辑、分步调试与精品订阅

  fun getSourceByUrl(url: String): LegadoBookSource? =
    _uiState.value.bookSources.firstOrNull { it.bookSourceUrl == url }

  fun saveEditedSource(originalUrl: String?, edited: LegadoBookSource) {
    val cleanUrl = edited.bookSourceUrl.trim()
    val cleanName = edited.bookSourceName.trim()
    if (cleanUrl.isEmpty() || cleanName.isEmpty()) {
      showToast("源 URL 和源名称不能为空")
      return
    }
    viewModelScope.launch {
      val now = System.currentTimeMillis()
      val updatedItem = edited.copy(
        bookSourceUrl = cleanUrl,
        bookSourceName = cleanName,
        lastUpdateTime = now,
      )
      val current = _uiState.value.bookSources
      val next = if (originalUrl != null && current.any { it.bookSourceUrl == originalUrl }) {
        current.mapNotNull {
          when (it.bookSourceUrl) {
            originalUrl -> updatedItem
            cleanUrl -> if (cleanUrl != originalUrl) null else updatedItem
            else -> it
          }
        }
      } else {
        listOf(updatedItem) + current.filterNot { it.bookSourceUrl == cleanUrl }
      }
      repository.saveBookSources(next)
      synchronized(exploreCategoryCache) { exploreCategoryCache.clear() }
      _uiState.update { it.copy(bookSources = next) }
      showToast("已保存书源「$cleanName」")
    }
  }

  fun startDebugSource(source: LegadoBookSource, keyword: String) {
    debugJob?.cancel()
    _uiState.update {
      it.copy(sourceDebug = SourceDebugUiState(isRunning = true, keyword = keyword, steps = emptyList()))
    }
    debugJob = viewModelScope.launch {
      engine.debugSource(source, keyword) { step ->
        _uiState.update { st ->
          st.copy(sourceDebug = st.sourceDebug.copy(steps = st.sourceDebug.steps + step))
        }
      }
      _uiState.update { st -> st.copy(sourceDebug = st.sourceDebug.copy(isRunning = false)) }
    }
  }

  fun stopDebugSource() {
    debugJob?.cancel()
    _uiState.update { st -> st.copy(sourceDebug = st.sourceDebug.copy(isRunning = false)) }
  }

  fun toggleSourceEnabled(sourceUrl: String) {
    viewModelScope.launch {
      val next = _uiState.value.bookSources.map {
        if (it.bookSourceUrl == sourceUrl) it.copy(enabled = !it.enabled) else it
      }
      repository.saveBookSources(next)
      _uiState.update { it.copy(bookSources = next) }
    }
  }

  fun batchSetSourcesEnabled(urls: Set<String>, enabled: Boolean) {
    if (urls.isEmpty()) return
    viewModelScope.launch {
      val next = _uiState.value.bookSources.map {
        if (it.bookSourceUrl in urls) it.copy(enabled = enabled) else it
      }
      repository.saveBookSources(next)
      _uiState.update { it.copy(bookSources = next) }
      showToast(if (enabled) "已启用 ${urls.size} 个书源" else "已停用 ${urls.size} 个书源")
    }
  }

  fun disableFailedOrEmptySources() {
    val badUrls = _uiState.value.sourceCheckResults
      .filterValues { it.state == SourceHealthState.FAILED || (!it.verifiedToc && it.state == SourceHealthState.SLOW && it.message.contains("空")) }
      .keys
    if (badUrls.isEmpty()) {
      showToast("暂无待停用的失效/空目录源")
      return
    }
    viewModelScope.launch {
      var disabledCount = 0
      val next = _uiState.value.bookSources.map {
        if (it.bookSourceUrl in badUrls && it.enabled) {
          disabledCount++
          it.copy(enabled = false)
        } else it
      }
      repository.saveBookSources(next)
      _uiState.update { it.copy(bookSources = next) }
      showToast("已停用 $disabledCount 个不可读/失效源")
    }
  }

  fun deleteSource(sourceUrl: String) {
    viewModelScope.launch {
      val next = _uiState.value.bookSources.filterNot { it.bookSourceUrl == sourceUrl }
      repository.saveBookSources(next)
      _uiState.update {
        it.copy(
          bookSources = next,
          sourceCheckResults = it.sourceCheckResults - sourceUrl,
        )
      }
      showToast("已删除该书源")
    }
  }

  /** 批量删除多选书源（支持用户主动删除任意选中书源；内置直连源可随时在「我的」中恢复） */
  fun deleteSourcesBatch(urls: Set<String>) {
    if (urls.isEmpty()) return
    viewModelScope.launch {
      val cur = _uiState.value.bookSources
      val next = cur.filterNot { it.bookSourceUrl in urls }
      val removed = cur.size - next.size
      repository.saveBookSources(next)
      _uiState.update {
        it.copy(
          bookSources = next,
          sourceCheckResults = it.sourceCheckResults - urls,
        )
      }
      showToast("已删除 $removed 个所选书源")
    }
  }

  /** 修复：不再跳过被标为失效的内置 API 源（避免按钮显示数量但清理 0 个），同时同步清除校验缓存 */
  fun deleteFailedSources() {
    viewModelScope.launch {
      val cur = _uiState.value.bookSources
      val failedUrls = _uiState.value.sourceCheckResults
        .filterValues { it.state == SourceHealthState.FAILED }
        .keys
      val removableUrls = cur.map { it.bookSourceUrl }.filter { it in failedUrls }.toSet()
      if (removableUrls.isEmpty()) {
        showToast("没有待清理的失效源")
        return@launch
      }
      val next = cur.filterNot { it.bookSourceUrl in removableUrls }
      val removed = cur.size - next.size
      repository.saveBookSources(next)
      _uiState.update {
        it.copy(
          bookSources = next,
          sourceCheckResults = it.sourceCheckResults - removableUrls,
        )
      }
      showToast("已清理 $removed 个失效书源")
    }
  }

  fun importSourcesFromRawJson(rawJson: String, originLabel: String = "手动粘贴") {
    viewModelScope.launch(safeCoroutineHandler) {
      // ★ 智能协议识别：若用户把 Mangayomi anime_index.json / .js / M3U / 苹果 CMS 粘贴进书源导入框，自动分流到影视扩展库！
      val detectedVideo = VideoSourceEngine.detectImportFormat(rawJson)
      if (detectedVideo != DetectedVideoImportKind.UNKNOWN) {
        importVideoSourceFromRawInternal(rawJson, urlHint = null, originLabel = originLabel, autoRouted = true)
        return@launch
      }
      val outcome = runCatching { BookSourceEngine.parseLegadoSourcesJson(rawJson) }
      if (outcome.isSuccess) {
        val parsed = outcome.getOrThrow()
        if (parsed.isEmpty()) {
          showToast("未识别到有效的 Legado JSON 书源")
          return@launch
        }
        val (merged, summary) = repository.mergeSources(_uiState.value.bookSources, parsed, originLabel)
        repository.saveBookSources(merged)
        _uiState.update { it.copy(bookSources = merged) }
        showToast("导入成功：新增 ${summary.addedCount}，更新 ${summary.updatedCount}（建议点一键校验筛选可读源）")
      } else {
        showToast("JSON 格式有误：${outcome.exceptionOrNull()?.message?.take(48) ?: "解析失败"}")
      }
    }
  }

  fun importSourcesFromFileUri(uri: Uri) {
    viewModelScope.launch {
      val outcome = runCatching {
        val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
          ?: throw IllegalStateException("无法打开文件")
        LocalBookImporter.decodeSmartText(bytes)
      }
      if (outcome.isSuccess) {
        importSourcesFromRawJson(outcome.getOrThrow(), "本地 JSON")
      } else {
        showToast("读取书源文件失败")
      }
    }
  }

  fun importSourcesFromUrl(url: String, mirrorUrl: String? = null, label: String = "网络导入") {
    val cleanUrl = url.trim()
    if (cleanUrl.isEmpty()) {
      showToast("请输入有效的书源 JSON 链接")
      return
    }
    viewModelScope.launch(safeCoroutineHandler) {
      _uiState.update { it.copy(isImportingUrl = true) }
      // 若 URL 明显是 Mangayomi 扩展索引 / .js / M3U / 苹果 CMS，直接走带 GitHub 镜像回退的影视导入
      if (VideoSourceEngine.looksLikeVideoSourceUrl(cleanUrl)) {
        val fetched = runCatching { videoEngine.fetchTextWithMirrors(cleanUrl) }
        _uiState.update { it.copy(isImportingUrl = false) }
        if (fetched.isSuccess) {
          val (rawText, usedUrl) = fetched.getOrThrow()
          val detected = VideoSourceEngine.detectImportFormat(rawText, cleanUrl)
          if (detected != DetectedVideoImportKind.UNKNOWN) {
            val viaMirror = if (usedUrl != cleanUrl) "（经镜像）" else ""
            importVideoSourceFromRawInternal(rawText, urlHint = cleanUrl, originLabel = "${VideoSourceEngine.deriveRepoDisplayName(cleanUrl)}$viaMirror", autoRouted = true)
            return@launch
          }
          // 若实际是 Legado JSON，则继续按 Legado 解析
          val leg = runCatching { BookSourceEngine.parseLegadoSourcesJson(rawText) }.getOrDefault(emptyList())
          if (leg.isNotEmpty()) {
            val (merged, summary) = repository.mergeSources(_uiState.value.bookSources, leg, label)
            repository.saveBookSources(merged)
            _uiState.update { it.copy(bookSources = merged) }
            showToast("$label：新增 ${summary.addedCount}，更新 ${summary.updatedCount}")
            return@launch
          }
        }
        showToast("拉取失败：${fetched.exceptionOrNull()?.message?.take(56) ?: "网络异常"}")
        return@launch
      }

      val outcome = runCatching { engine.fetchSourcesFromUrl(cleanUrl, mirrorUrl) }
      if (outcome.isSuccess) {
        _uiState.update { it.copy(isImportingUrl = false) }
        val (parsed, usedUrl) = outcome.getOrThrow()
        if (parsed.isEmpty()) {
          // 兜底再拉取原文判断是否为 Mangayomi 影视扩展仓库
          val probe = runCatching { videoEngine.fetchTextWithMirrors(cleanUrl) }.getOrNull()
          if (probe != null && VideoSourceEngine.detectImportFormat(probe.first, cleanUrl) != DetectedVideoImportKind.UNKNOWN) {
            importVideoSourceFromRawInternal(probe.first, urlHint = cleanUrl, originLabel = VideoSourceEngine.deriveRepoDisplayName(cleanUrl), autoRouted = true)
            return@launch
          }
        }
        val (merged, summary) = repository.mergeSources(_uiState.value.bookSources, parsed, label)
        repository.saveBookSources(merged)
        _uiState.update { it.copy(bookSources = merged) }
        val mirrorTag = if (mirrorUrl != null && usedUrl == mirrorUrl) "（经镜像）" else ""
        showToast("$label$mirrorTag：新增 ${summary.addedCount}，更新 ${summary.updatedCount}")
      } else {
        // 兜底：若普通 Legado 解析失败，尝试用镜像拉取检测是否影视源
        val probe = runCatching { videoEngine.fetchTextWithMirrors(cleanUrl) }.getOrNull()
        _uiState.update { it.copy(isImportingUrl = false) }
        if (probe != null && VideoSourceEngine.detectImportFormat(probe.first, cleanUrl) != DetectedVideoImportKind.UNKNOWN) {
          importVideoSourceFromRawInternal(probe.first, urlHint = cleanUrl, originLabel = VideoSourceEngine.deriveRepoDisplayName(cleanUrl), autoRouted = true)
          return@launch
        }
        showToast("拉取失败：${outcome.exceptionOrNull()?.message?.take(56) ?: "网络异常"}")
      }
    }
  }

  fun importSubscription(sub: SourceSubscription) {
    viewModelScope.launch {
      _uiState.update { it.copy(importingSubscriptionId = sub.id) }
      val outcome = runCatching { engine.fetchSourcesFromUrl(sub.url, sub.mirrorUrl) }
      _uiState.update { it.copy(importingSubscriptionId = null) }
      if (outcome.isSuccess) {
        val (parsed, usedUrl) = outcome.getOrThrow()
        val (merged, summary) = repository.mergeSources(_uiState.value.bookSources, parsed, sub.name)
        repository.saveBookSources(merged)
        _uiState.update { it.copy(bookSources = merged) }
        val viaMirror = if (sub.mirrorUrl != null && usedUrl == sub.mirrorUrl) " · 备用链" else ""
        showToast("「${sub.name}」导入完成：+${summary.addedCount} / 更新 ${summary.updatedCount}$viaMirror")
      } else {
        showToast("无法连接「${sub.name}」，可检查网络/代理或复制链接手动导入")
      }
    }
  }

  fun restoreBuiltinSources() {
    viewModelScope.launch {
      val bundled = repository.loadBundledCuratedSources()
      val (merged, summary) = repository.mergeSources(_uiState.value.bookSources, bundled, "内置直连源")
      repository.saveBookSources(merged)
      _uiState.update { it.copy(bookSources = merged) }
      showToast("已恢复内置书源（新增 ${summary.addedCount}，更新 ${summary.updatedCount}）")
    }
  }

  fun checkAllEnabledSources(targetsOverride: List<LegadoBookSource>? = null) {
    if (_uiState.value.isCheckingSources) {
      checkJob?.cancel()
      _uiState.update { it.copy(isCheckingSources = false) }
      showToast("已停止书源校验")
      return
    }
    val targets = targetsOverride ?: _uiState.value.bookSources.filter { it.enabled }
    if (targets.isEmpty()) {
      showToast("没有待校验的书源")
      return
    }
    checkJob = viewModelScope.launch {
      val initialMap = _uiState.value.sourceCheckResults.toMutableMap()
      targets.forEach { src ->
        initialMap[src.bookSourceUrl] = SourceCheckResult(src.bookSourceUrl, SourceHealthState.CHECKING, 0, "检测中")
      }
      _uiState.update {
        it.copy(
          isCheckingSources = true,
          checkedSourceProgress = 0 to targets.size,
          sourceCheckResults = initialMap,
        )
      }
      var done = 0
      var lastEmit = 0L
      val pending = LinkedHashMap<String, SourceCheckResult>()
      engine.checkSourcesBatch(targets, deepVerifyToc = true) { res ->
        synchronized(pending) {
          pending[res.sourceUrl] = res
          done++
        }
        val now = System.currentTimeMillis()
        if (now - lastEmit >= 240L || done == targets.size) {
          lastEmit = now
          val batch = synchronized(pending) { pending.toMap().also { pending.clear() } }
          _uiState.update { state ->
            state.copy(
              checkedSourceProgress = done to targets.size,
              sourceCheckResults = state.sourceCheckResults + batch,
            )
          }
        }
      }
      val leftover = synchronized(pending) { pending.toMap() }
      _uiState.update { state ->
        val merged = state.sourceCheckResults + leftover
        state.copy(isCheckingSources = false, checkedSourceProgress = targets.size to targets.size, sourceCheckResults = merged)
      }
      val okCount = _uiState.value.sourceCheckResults.values.count { it.verifiedToc }
      showToast("深度校验完成：$okCount / ${targets.size} 源验证可读（含目录）")
    }
  }

  fun checkSingleSource(source: LegadoBookSource) {
    viewModelScope.launch {
      _uiState.update {
        it.copy(
          sourceCheckResults = it.sourceCheckResults + (
            source.bookSourceUrl to SourceCheckResult(source.bookSourceUrl, SourceHealthState.CHECKING, 0, "测速+验证目录…")
            ),
        )
      }
      val res = engine.checkSource(source, deepVerifyToc = true)
      _uiState.update {
        it.copy(sourceCheckResults = it.sourceCheckResults + (res.sourceUrl to res))
      }
    }
  }

  fun exportSourcesJson(): String = repository.exportSourcesJson(_uiState.value.bookSources)

  // endregion

  // region 主题与阅读器设置

  fun setThemePreset(preset: ArchiveThemePreset) =
    updateSettings { it.copy(themePreset = preset, darkTheme = preset.isDark) }

  fun toggleDarkTheme() = updateSettings {
    val curDark = it.effectiveThemePreset.isDark
    val targetPreset = if (curDark) ArchiveThemePreset.PAPER_MONO else ArchiveThemePreset.CHARCOAL_INK
    it.copy(darkTheme = !curDark, themePreset = targetPreset)
  }
  fun toggleGridLines() = updateSettings { it.copy(showShelfGridLines = !it.showShelfGridLines) }
  fun setNovelFontSize(sp: Float) = updateSettings { it.copy(novelFontSizeSp = sp.coerceIn(13f, 26f)) }
  fun setNovelLineHeight(mult: Float) = updateSettings { it.copy(novelLineHeightMultiplier = mult.coerceIn(1.4f, 2.3f)) }
  fun setNovelHorizontalPadding(dp: Int) = updateSettings { it.copy(novelHorizontalPaddingDp = dp.coerceIn(12, 40)) }
  fun setReaderPaperTheme(paper: ReaderPaperTheme) = updateSettings { it.copy(readerPaperTheme = paper) }
  fun setComicReadingMode(mode: ComicReadingMode) = updateSettings { it.copy(comicReadingMode = mode) }
  fun setSearchConcurrency(threads: Int) = updateSettings { it.copy(searchConcurrency = threads.coerceIn(4, 24)) }
  fun toggleShowNsfwVideoSources() = updateSettings { it.copy(showNsfwVideoSources = !it.showNsfwVideoSources) }
  fun setVideoDefaultSpeed(speed: Float) = updateSettings { it.copy(videoDefaultSpeed = speed.coerceIn(0.5f, 3.0f)) }
  fun toggleVideoAutoPlayNext() = updateSettings { it.copy(videoAutoPlayNext = !it.videoAutoPlayNext) }
  fun setVideoSkipIntroSec(sec: Int) = updateSettings { it.copy(videoSkipIntroSec = sec.coerceIn(0, 300)) }
  fun setVideoSkipOutroSec(sec: Int) = updateSettings { it.copy(videoSkipOutroSec = sec.coerceIn(0, 300)) }

  // region 影视放映室（Cinema Archive · Mangayomi JS / TVBox / T4 / 苹果 CMS / M3U / 公版影库 / 本地视频）

  /** 按需懒加载放映室片单（切入「放映室」Tab 时触发，避免 App 冷启动运行第三方原生插件） */
  fun ensureVideoFeedLoaded() {
    val v = _uiState.value.video
    if (v.isLoadingFeed || v.feedItems.isNotEmpty() || v.feedError != null) return
    val src = v.sources.firstOrNull { it.id == v.selectedSourceId && it.enabled && it.isSupportedRuntime } ?: return
    loadVideoFeedPage(src, v.feedMode, categoryId = v.selectedCategoryId, page = 1, append = false)
  }

  fun selectVideoSource(sourceId: String) {
    val src = _uiState.value.video.sources.firstOrNull { it.id == sourceId } ?: return
    if (!src.isSupportedRuntime) {
      showToast("「${src.name}」为 Dart 扩展，当前仅支持 JavaScript 扩展")
      return
    }
    updateSettings { it.copy(lastVideoSourceId = sourceId) }
    _uiState.update {
      it.copy(
        video = it.video.copy(
          selectedSourceId = sourceId,
          feedCategories = emptyList(),
          selectedCategoryId = "",
          folderStack = emptyList(),
          feedStyleType = src.styleType,
          feedStyleRatio = src.styleRatio,
          page = 1,
          hasMore = false,
          feedError = null,
          feedItems = emptyList(),
        ),
      )
    }
    loadVideoFeedPage(src, _uiState.value.video.feedMode, categoryId = "", page = 1, append = false)
  }

  /** 切换当前影视站点的分类标签（空串表示回到「推荐 / 首页」） */
  fun selectVideoCategory(categoryId: String) {
    val v = _uiState.value.video
    if (v.selectedCategoryId == categoryId && v.folderStack.isEmpty() && v.feedItems.isNotEmpty()) return
    val src = v.sources.firstOrNull { it.id == v.selectedSourceId } ?: return
    _uiState.update {
      it.copy(
        video = it.video.copy(
          selectedCategoryId = categoryId,
          folderStack = emptyList(),
          page = 1,
          hasMore = false,
          feedError = null,
          feedItems = emptyList(),
        ),
      )
    }
    loadVideoFeedPage(src, v.feedMode, categoryId = categoryId, page = 1, append = false)
  }

  /** 进入 TVBox 文件夹条目（`vod_tag == "folder"`） */
  fun openVideoFolder(item: VideoItem) {
    val v = _uiState.value.video
    val src = v.sources.firstOrNull { it.id == v.selectedSourceId } ?: return
    val nextStack = v.folderStack + (item.link to item.title)
    _uiState.update {
      it.copy(
        video = it.video.copy(
          folderStack = nextStack,
          page = 1,
          hasMore = false,
          feedError = null,
          feedItems = emptyList(),
        ),
      )
    }
    loadVideoFeedPage(src, v.feedMode, categoryId = item.link, page = 1, append = false)
  }

  /** 返回上一级文件夹或退出文件夹回到当前分类 */
  fun popVideoFolder() {
    val v = _uiState.value.video
    if (v.folderStack.isEmpty()) return
    val src = v.sources.firstOrNull { it.id == v.selectedSourceId } ?: return
    val nextStack = v.folderStack.dropLast(1)
    val targetCat = nextStack.lastOrNull()?.first ?: v.selectedCategoryId
    _uiState.update {
      it.copy(
        video = it.video.copy(
          folderStack = nextStack,
          page = 1,
          hasMore = false,
          feedError = null,
          feedItems = emptyList(),
        ),
      )
    }
    loadVideoFeedPage(src, v.feedMode, categoryId = targetCat, page = 1, append = false)
  }

  @Volatile
  private var lastVideoActionAtMs: Long = 0L

  fun refreshStoragePermissionState(granted: Boolean) {
    val prev = _uiState.value.video.hasStoragePermission
    if (prev == granted) return
    _uiState.update { it.copy(video = it.video.copy(hasStoragePermission = granted)) }
    if (!prev && granted) {
      showToast("存储权限已开启，网盘扫码登录状态可正常保存")
    }
  }

  /** 从夸克/UC/阿里/系统设置页切回本应用时：若刚触发过网盘扫码或配置动作，延迟轻柔刷新当前站点状态 */
  fun onAppResumed() {
    val elapsed = System.currentTimeMillis() - lastVideoActionAtMs
    if (elapsed in 1_500L..180_000L) {
      val v = _uiState.value.video
      val src = v.sources.firstOrNull { it.id == v.selectedSourceId } ?: return
      val looksConfigOrError = v.feedError != null ||
        v.feedItems.any { it.isAction } ||
        src.name.contains("配置") ||
        src.name.contains("云盘") ||
        src.name.contains("网盘")
      if (looksConfigOrError && !v.isLoadingFeed) {
        viewModelScope.launch(safeCoroutineHandler) {
          kotlinx.coroutines.delay(900L)
          val cur = _uiState.value.video
          if (!cur.isLoadingFeed && cur.selectedSourceId == src.id) {
            val activeCat = cur.folderStack.lastOrNull()?.first ?: cur.selectedCategoryId
            loadVideoFeedPage(src, cur.feedMode, categoryId = activeCat, page = 1, append = false)
          }
        }
      }
    }
  }

  /** 执行 TVBox 配置项交互（如网盘扫码登录、清除 Cookie、自定义排序、线路设置等） */
  fun triggerVideoAction(item: VideoItem) {
    val v = _uiState.value.video
    val src = v.sources.firstOrNull { it.id == item.sourceId }
      ?: v.sources.firstOrNull { it.id == v.selectedSourceId }
      ?: return
    val payload = item.action.ifBlank { item.link }
    if (payload.isBlank()) return
    lastVideoActionAtMs = System.currentTimeMillis()
    if (!v.hasStoragePermission) {
      showToast("请先授予存储权限，否则网盘扫码登录成功后无法保存登录状态")
      com.sujuan.archive.MainActivity.requestStoragePermissionIfNeeded()
    }
    runVideoActionInternal(src, payload, isCallback = false)
  }

  /** 提交 TVBox 交互弹窗中的用户选项或表单输入 */
  fun submitVideoActionDialog(payloadJson: String) {
    val dlg = _uiState.value.video.activeActionDialog ?: return
    val src = _uiState.value.video.sources.firstOrNull { it.id == dlg.sourceId }
      ?: _uiState.value.video.sources.firstOrNull { it.id == _uiState.value.video.selectedSourceId }
      ?: return
    _uiState.update { it.copy(video = it.video.copy(activeActionDialog = null)) }
    runVideoActionInternal(src, payloadJson, isCallback = true)
  }

  fun dismissVideoActionDialog() {
    _uiState.update { it.copy(video = it.video.copy(activeActionDialog = null)) }
  }

  private fun runVideoActionInternal(source: VideoSource, payload: String, isCallback: Boolean) {
    viewModelScope.launch(safeCoroutineHandler) {
      _uiState.update { it.copy(video = it.video.copy(isRunningAction = true)) }
      val outcome = runCatching {
        videoEngine.executeVideoAction(source, payload, isCallback = isCallback)
      }
      _uiState.update { it.copy(video = it.video.copy(isRunningAction = false)) }
      if (outcome.isFailure) {
        showToast("配置执行异常：${outcome.exceptionOrNull()?.message?.take(100) ?: "请重试"}")
        return@launch
      }
      val res = outcome.getOrThrow()
      if (res.dialog != null) {
        _uiState.update { it.copy(video = it.video.copy(activeActionDialog = res.dialog)) }
      }
      if (!res.message.isNullOrBlank()) {
        showToast(res.message)
      }
      if (res.shouldRefresh && res.dialog == null) {
        val cur = _uiState.value.video
        if (cur.selectedSourceId == source.id) {
          val activeCat = cur.folderStack.lastOrNull()?.first ?: cur.selectedCategoryId
          loadVideoFeedPage(source, cur.feedMode, categoryId = activeCat, page = 1, append = false)
        }
      }
    }
  }

  fun setCustomVideoUserAgent(ua: String) {
    val trimmed = ua.trim()
    updateSettings { it.copy(customVideoUserAgent = trimmed) }
    showToast(if (trimmed.isEmpty()) "已恢复自动智能 UA" else "已设置影视请求 UA")
  }

  fun setVideoFeedMode(mode: VideoFeedMode) {
    val v = _uiState.value.video
    if (v.feedMode == mode) return
    _uiState.update { it.copy(video = it.video.copy(feedMode = mode, selectedCategoryId = "", page = 1)) }
    val src = v.sources.firstOrNull { it.id == v.selectedSourceId } ?: return
    loadVideoFeedPage(src, mode, categoryId = "", page = 1, append = false)
  }

  fun refreshVideoFeed() {
    val v = _uiState.value.video
    val src = v.sources.firstOrNull { it.id == v.selectedSourceId } ?: return
    // 用户点击「重试/刷新」时自动清除历史熔断黑名单，允许重新加载恢复
    videoEngine.clearNativeCrashBlacklist()
    val activeCat = v.folderStack.lastOrNull()?.first ?: v.selectedCategoryId
    loadVideoFeedPage(src, v.feedMode, categoryId = activeCat, page = 1, append = false)
  }

  fun loadMoreVideoFeed() {
    val v = _uiState.value.video
    if (v.isLoadingFeed || !v.hasMore) return
    val src = v.sources.firstOrNull { it.id == v.selectedSourceId } ?: return
    val activeCat = v.folderStack.lastOrNull()?.first ?: v.selectedCategoryId
    loadVideoFeedPage(src, v.feedMode, categoryId = activeCat, page = v.page + 1, append = true)
  }

  private fun loadVideoFeedPage(
    source: VideoSource,
    mode: VideoFeedMode,
    categoryId: String = "",
    page: Int,
    append: Boolean,
  ) {
    videoFeedJob?.cancel()
    _uiState.update {
      it.copy(video = it.video.copy(isLoadingFeed = true, feedError = if (append) it.video.feedError else null))
    }
    videoFeedJob = viewModelScope.launch(safeCoroutineHandler) {
      val outcome = try {
        val result = when {
          categoryId.isNotBlank() -> videoEngine.fetchCategoryFeed(source, categoryId, page)
          mode == VideoFeedMode.POPULAR -> videoEngine.fetchPopular(source, page)
          else -> videoEngine.fetchLatest(source, page)
        }
        Result.success(result)
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        Result.failure(t)
      }
      if (outcome.isSuccess) {
        val feed = outcome.getOrThrow()
        val watchIds = _uiState.value.video.watchlist.map { it.id }.toSet()
        val synced = feed.items.map { it.copy(inWatchlist = it.id in watchIds) }
        val markCached = source.kind == VideoSourceKind.MANGAYOMI_JS && videoEngine.hasCachedExtensionCode(source.id)
        _uiState.update { s ->
          val prev = if (append) s.video.feedItems else emptyList()
          val merged = (prev + synced).distinctBy { "${it.sourceId}|${it.link}" }
          val nextSources = if (markCached && !source.hasCachedCode) {
            s.video.sources.map { if (it.id == source.id) it.copy(hasCachedCode = true) else it }
          } else s.video.sources
          val nextCats = if (feed.categories.isNotEmpty()) feed.categories else s.video.feedCategories
          s.copy(
            video = s.video.copy(
              sources = nextSources,
              feedCategories = nextCats,
              feedItems = merged,
              feedStyleType = feed.styleType.ifBlank { source.styleType },
              feedStyleRatio = if (feed.styleRatio > 0f) feed.styleRatio else source.styleRatio,
              page = if (synced.isNotEmpty()) page else s.video.page,
              hasMore = feed.hasNextPage && (!append || merged.size > prev.size),
              isLoadingFeed = false,
              feedError = if (merged.isEmpty()) "该站点暂未返回片单，可在顶部切换其他影视站点或直播源" else null,
            ),
          )
        }
      } else {
        val msg = outcome.exceptionOrNull()?.message?.take(140) ?: "加载失败"
        _uiState.update { s ->
          s.copy(
            video = s.video.copy(
              isLoadingFeed = false,
              hasMore = if (append) false else s.video.hasMore,
              feedError = msg,
            ),
          )
        }
      }
    }
  }

  /** 从 URL 导入 Mangayomi 仓库索引（`anime_index.json`）、单文件 `.js`、苹果 CMS JSON API 或 M3U 片单 */
  fun importVideoSourceFromUrl(url: String, customName: String = "") {
    val cleanUrl = url.trim()
    if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
      showToast("请输入有效的 http / https 链接")
      return
    }
    viewModelScope.launch(safeCoroutineHandler) {
      videoEngine.clearNativeCrashBlacklist()
      _uiState.update { it.copy(video = it.video.copy(isImporting = true)) }
      val customUa = _uiState.value.settings.customVideoUserAgent
      val fetched = runCatching { videoEngine.fetchTextWithMirrors(cleanUrl, customUa = customUa) }
      _uiState.update { it.copy(video = it.video.copy(isImporting = false)) }
      if (fetched.isFailure) {
        showToast("拉取失败：${fetched.exceptionOrNull()?.message?.take(110) ?: "请检查网络或接口地址"}")
        return@launch
      }
      val (raw, usedUrl) = fetched.getOrThrow()
      val mirrorNote = if (usedUrl != cleanUrl) " · 智能线路" else ""
      val label = customName.trim().ifBlank { VideoSourceEngine.deriveRepoDisplayName(cleanUrl) } + mirrorNote
      importVideoSourceFromRawInternal(raw, urlHint = usedUrl, originLabel = label, autoRouted = false)
    }
  }

  fun importVideoSourceFromRaw(rawText: String, label: String = "手动粘贴") {
    viewModelScope.launch(safeCoroutineHandler) {
      videoEngine.clearNativeCrashBlacklist()
      importVideoSourceFromRawInternal(rawText, urlHint = null, originLabel = label, autoRouted = false)
    }
  }

  fun importVideoSourceFromFileUri(uri: Uri) {
    viewModelScope.launch(safeCoroutineHandler) {
      val outcome = runCatching {
        val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
          ?: throw IllegalStateException("无法读取所选文件")
        VideoSourceEngine.extractTextFromRawBytes(bytes)
      }
      if (outcome.isSuccess) {
        videoEngine.clearNativeCrashBlacklist()
        importVideoSourceFromRawInternal(outcome.getOrThrow(), urlHint = uri.lastPathSegment, originLabel = "本地导入", autoRouted = false)
      } else {
        showToast("读取扩展文件失败")
      }
    }
  }

  private suspend fun importVideoSourceFromRawInternal(
    raw: String,
    urlHint: String?,
    originLabel: String,
    autoRouted: Boolean,
  ) {
    val kind = VideoSourceEngine.detectImportFormat(raw, urlHint.orEmpty())
    val now = System.currentTimeMillis()
    var skippedJarCount = 0
    val parsed: List<VideoSource> = when (kind) {
      DetectedVideoImportKind.MANGAYOMI_INDEX -> {
        runCatching { VideoSourceEngine.parseMangayomiIndexJson(raw, repoUrl = urlHint) }.getOrDefault(emptyList())
      }
      DetectedVideoImportKind.MANGAYOMI_SINGLE_JS -> {
        val list = runCatching { VideoSourceEngine.parseMangayomiSingleJs(raw, sourceCodeUrl = urlHint) }.getOrDefault(emptyList())
        list.forEach { src -> videoEngine.saveExtensionCode(src.id, raw) }
        list
      }
      DetectedVideoImportKind.TVBOX_CONFIG -> {
        val res = runCatching { VideoSourceEngine.parseTvBoxConfigJson(raw, sourceUrl = urlHint) }
          .getOrDefault(com.sujuan.archive.data.engine.TvBoxParseResult(emptyList()))
        skippedJarCount = res.skippedJarSiteCount
        res.sources
      }
      DetectedVideoImportKind.TVBOX_MULTI_REPO -> {
        val res = runCatching { VideoSourceEngine.parseTvBoxConfigJson(raw, sourceUrl = urlHint) }
          .getOrDefault(com.sujuan.archive.data.engine.TvBoxParseResult(emptyList()))
        var collected: List<VideoSource> = emptyList()
        for (repoPair in res.multiRepoUrls.take(6)) {
          val subFetched = runCatching { videoEngine.fetchTextWithMirrors(repoPair.second) }.getOrNull() ?: continue
          val subRes = runCatching { VideoSourceEngine.parseTvBoxConfigJson(subFetched.first, sourceUrl = repoPair.second) }
            .getOrDefault(com.sujuan.archive.data.engine.TvBoxParseResult(emptyList()))
          if (subRes.sources.isNotEmpty()) {
            skippedJarCount = subRes.skippedJarSiteCount
            collected = subRes.sources
            break
          }
        }
        collected
      }
      DetectedVideoImportKind.MACCMS_JSON, DetectedVideoImportKind.MACCMS_XML -> {
        val api = urlHint?.takeIf { it.startsWith("http") }
        if (api == null) {
          showToast("苹果 CMS 接口请通过「URL 链接」导入")
          return
        }
        val normApi = VideoSourceEngine.normalizeNetworkUrl(api)
        val name = originLabel.ifBlank { VideoSourceEngine.deriveRepoDisplayName(api) }
        listOf(
          VideoSource(
            id = "cms:${kotlin.math.abs(normApi.hashCode())}",
            name = name,
            kind = VideoSourceKind.MACCMS_JSON,
            baseUrl = normApi.substringBefore("/api.php").ifBlank { normApi },
            apiUrl = normApi,
            lang = "zh",
            enabled = true,
            hasCachedCode = true,
            addedAt = now,
            lastUpdatedAt = now,
          ),
        )
      }
      DetectedVideoImportKind.M3U_PLAYLIST, DetectedVideoImportKind.TVBOX_TXT_LIVE -> {
        val seed = urlHint ?: raw.take(160)
        val id = "m3u:${kotlin.math.abs(seed.hashCode())}"
        val name = originLabel.ifBlank { "直播 / M3U 片单" }
        videoEngine.saveExtensionCode(id, raw)
        listOf(
          VideoSource(
            id = id,
            name = name,
            kind = VideoSourceKind.M3U_PLAYLIST,
            baseUrl = urlHint.orEmpty(),
            sourceCodeUrl = urlHint?.takeIf { it.startsWith("http") },
            lang = "zh",
            enabled = true,
            hasCachedCode = true,
            addedAt = now,
            lastUpdatedAt = now,
          ),
        )
      }
      DetectedVideoImportKind.UNKNOWN -> {
        showToast("未识别为 Mangayomi / TVBox / 苹果 CMS / M3U 影视源格式")
        return
      }
    }

    if (parsed.isEmpty()) {
      val msg = if (skippedJarCount > 0) {
        "该 TVBox 配置中全部 $skippedJarCount 个站点均依赖加密 DEX JAR 插件，暂无法直接解析；建议导入含 T4 / 苹果 CMS / 直播单或 Mangayomi JS 仓库"
      } else {
        "未在内容中解析到有效影视扩展"
      }
      showToast(msg)
      return
    }

    val (merged, summary) = repository.mergeVideoSources(_uiState.value.video.sources, parsed, originLabel)
    repository.saveVideoSources(merged)

    var nextRepos = _uiState.value.video.repos
    val isRepoStyle = kind == DetectedVideoImportKind.MANGAYOMI_INDEX ||
      kind == DetectedVideoImportKind.TVBOX_CONFIG ||
      kind == DetectedVideoImportKind.TVBOX_MULTI_REPO
    if (isRepoStyle && !urlHint.isNullOrBlank() && urlHint.startsWith("http")) {
      val repoRec = VideoRepoRecord(
        url = urlHint,
        name = VideoSourceEngine.deriveRepoDisplayName(urlHint),
        totalCount = parsed.size + skippedJarCount,
        supportedJsCount = parsed.count { it.isSupportedRuntime },
        lastSyncedAt = now,
      )
      nextRepos = (listOf(repoRec) + nextRepos.filterNot { it.url == urlHint })
      repository.saveVideoRepos(nextRepos)
    }

    _uiState.update { s ->
      s.copy(video = s.video.copy(sources = merged, repos = nextRepos))
    }

    // 导入新配置/仓库后自动切到首个推荐可搜索点播站点（自动跳过公告/公众号提示位），回到放映室直接满屏可播！
    val firstGood = parsed.firstOrNull { src ->
      src.enabled && src.isSupportedRuntime && !src.isNsfw && src.searchable &&
        src.kind != VideoSourceKind.M3U_PLAYLIST &&
        !src.apiUrl.contains("Config", true) &&
        !src.apiUrl.contains("Push", true) &&
        !src.apiUrl.contains("MyDrive", true) &&
        !src.name.startsWith("📢") &&
        !src.name.contains("公告") &&
        !src.name.contains("公众号") &&
        !src.name.contains("免费")
    } ?: parsed.firstOrNull { src ->
      src.enabled && src.isSupportedRuntime && !src.isNsfw &&
        src.kind != VideoSourceKind.M3U_PLAYLIST &&
        !src.apiUrl.contains("Config", true) &&
        !src.apiUrl.contains("Push", true)
    } ?: parsed.firstOrNull { it.enabled && it.isSupportedRuntime && !it.isNsfw }
    if (firstGood != null) {
      selectVideoSource(firstGood.id)
    }

    val prefix = if (autoRouted) "已自动识别并导入「放映室」：" else "「$originLabel」导入完成："
    val extra = buildList {
      if (summary.nsfwCount > 0 && !_uiState.value.settings.showNsfwVideoSources) {
        add("默认隐藏 ${summary.nsfwCount} 个 NSFW")
      }
      if (summary.unsupportedDartCount > 0) {
        add("${summary.unsupportedDartCount} 个 Dart 暂不支持")
      }
      if (skippedJarCount > 0) {
        add("跳过 $skippedJarCount 个无 JAR 站点")
      }
    }.joinToString("，").let { if (it.isNotEmpty()) "（$it）" else "" }
    showToast("${prefix}共 ${parsed.size} 源（新增 ${summary.addedCount} / 更新 ${summary.updatedCount}）$extra")
  }

  fun syncVideoRepo(repo: VideoRepoRecord) {
    viewModelScope.launch(safeCoroutineHandler) {
      _uiState.update { it.copy(video = it.video.copy(syncingRepoUrl = repo.url)) }
      val fetched = runCatching { videoEngine.fetchTextWithMirrors(repo.url) }
      _uiState.update { it.copy(video = it.video.copy(syncingRepoUrl = null)) }
      if (fetched.isSuccess) {
        importVideoSourceFromRawInternal(fetched.getOrThrow().first, urlHint = repo.url, originLabel = repo.name, autoRouted = false)
      } else {
        showToast("同步「${repo.name}」失败：${fetched.exceptionOrNull()?.message?.take(48) ?: "网络异常"}")
      }
    }
  }

  fun removeVideoRepo(repoUrl: String, deleteExtensions: Boolean = false) {
    viewModelScope.launch(safeCoroutineHandler) {
      val nextRepos = _uiState.value.video.repos.filterNot { it.url == repoUrl }
      repository.saveVideoRepos(nextRepos)
      var nextSources = _uiState.value.video.sources
      if (deleteExtensions) {
        nextSources.filter { it.repoUrl == repoUrl }.forEach { videoEngine.deleteExtensionCode(it.id) }
        nextSources = nextSources.filterNot { it.repoUrl == repoUrl }
        repository.saveVideoSources(nextSources)
      }
      _uiState.update { s ->
        val sel = if (nextSources.any { it.id == s.video.selectedSourceId }) s.video.selectedSourceId
        else nextSources.firstOrNull { it.enabled && it.isSupportedRuntime }?.id.orEmpty()
        s.copy(
          video = s.video.copy(
            repos = nextRepos,
            sources = nextSources,
            selectedSourceId = sel,
            feedItems = if (sel.isEmpty()) emptyList() else s.video.feedItems,
          ),
        )
      }
      showToast(if (deleteExtensions) "已移除仓库及其扩展" else "已移除仓库记录")
    }
  }

  fun toggleVideoSourceEnabled(sourceId: String) {
    viewModelScope.launch(safeCoroutineHandler) {
      val next = _uiState.value.video.sources.map {
        if (it.id == sourceId) it.copy(enabled = !it.enabled) else it
      }
      repository.saveVideoSources(next)
      _uiState.update { it.copy(video = it.video.copy(sources = next)) }
    }
  }

  fun deleteVideoSource(sourceId: String) {
    viewModelScope.launch(safeCoroutineHandler) {
      val target = _uiState.value.video.sources.firstOrNull { it.id == sourceId } ?: return@launch
      videoEngine.deleteExtensionCode(sourceId)
      val next = _uiState.value.video.sources.filterNot { it.id == sourceId }
      repository.saveVideoSources(next)
      _uiState.update { s ->
        val sel = if (s.video.selectedSourceId == sourceId) {
          next.firstOrNull { it.enabled && it.isSupportedRuntime }?.id.orEmpty()
        } else s.video.selectedSourceId
        s.copy(
          video = s.video.copy(
            sources = next,
            selectedSourceId = sel,
            feedItems = if (sel != s.video.selectedSourceId) emptyList() else s.video.feedItems,
          ),
        )
      }
      showToast("已删除片源「${target.name}」")
    }
  }

  fun refreshVideoExtensionCode(source: VideoSource) {
    if (source.kind != VideoSourceKind.MANGAYOMI_JS || !source.isSupportedRuntime) return
    viewModelScope.launch(safeCoroutineHandler) {
      val ok = runCatching { videoEngine.ensureExtensionCode(source, forceRefresh = true) }
      if (ok.isSuccess) {
        val next = _uiState.value.video.sources.map {
          if (it.id == source.id) it.copy(hasCachedCode = true, lastUpdatedAt = System.currentTimeMillis()) else it
        }
        repository.saveVideoSources(next)
        _uiState.update { it.copy(video = it.video.copy(sources = next)) }
        showToast("已缓存「${source.name}」最新 JS 源码")
      } else {
        showToast("下载失败：${ok.exceptionOrNull()?.message?.take(48) ?: "网络超时"}")
      }
    }
  }

  fun prefetchAllVideoExtensions() {
    if (_uiState.value.video.isPrefetchingAll) {
      videoPrefetchJob?.cancel()
      _uiState.update { it.copy(video = it.video.copy(isPrefetchingAll = false)) }
      return
    }
    val targets = _uiState.value.video.sources.filter {
      it.kind == VideoSourceKind.MANGAYOMI_JS && it.isSupportedRuntime && it.enabled && !it.sourceCodeUrl.isNullOrBlank()
    }
    if (targets.isEmpty()) {
      showToast("暂无待缓存的已启用 JS 扩展")
      return
    }
    videoPrefetchJob = viewModelScope.launch(safeCoroutineHandler) {
      _uiState.update { it.copy(video = it.video.copy(isPrefetchingAll = true, prefetchProgress = 0 to targets.size)) }
      var done = 0
      var success = 0
      val cachedIds = HashSet<String>()
      for (src in targets) {
        val res = runCatching { videoEngine.ensureExtensionCode(src, forceRefresh = false) }
        done++
        if (res.isSuccess) {
          success++
          cachedIds += src.id
        }
        _uiState.update { it.copy(video = it.video.copy(prefetchProgress = done to targets.size)) }
      }
      val next = _uiState.value.video.sources.map {
        if (it.id in cachedIds) it.copy(hasCachedCode = true) else it
      }
      repository.saveVideoSources(next)
      _uiState.update { it.copy(video = it.video.copy(sources = next, isPrefetchingAll = false)) }
      showToast("JS 源码缓存完成：$success / ${targets.size} 成功")
    }
  }

  fun openVideoSourcePreferences(source: VideoSource) {
    _uiState.update {
      it.copy(video = it.video.copy(editingPrefsSource = source, editingPrefsSchema = emptyList(), isLoadingPrefs = true))
    }
    viewModelScope.launch(safeCoroutineHandler) {
      val schema = runCatching { videoEngine.fetchSourcePreferences(source) }.getOrDefault(emptyList())
      _uiState.update {
        it.copy(video = it.video.copy(editingPrefsSchema = schema, isLoadingPrefs = false))
      }
    }
  }

  fun closeVideoSourcePreferences() {
    _uiState.update { it.copy(video = it.video.copy(editingPrefsSource = null, editingPrefsSchema = emptyList(), isLoadingPrefs = false)) }
  }

  fun updateVideoSourcePreference(sourceId: String, key: String, value: String, silent: Boolean = false) {
    viewModelScope.launch(safeCoroutineHandler) {
      val next = _uiState.value.video.sources.map { src ->
        if (src.id == sourceId) src.copy(preferences = src.preferences + (key to value)) else src
      }
      repository.saveVideoSources(next)
      _uiState.update { s ->
        val updatedEditing = s.video.editingPrefsSource?.let { ed ->
          if (ed.id == sourceId) ed.copy(preferences = ed.preferences + (key to value)) else ed
        }
        s.copy(video = s.video.copy(sources = next, editingPrefsSource = updatedEditing))
      }
      if (!silent) showToast("已保存扩展配置")
    }
  }

  fun importLocalVideoUri(uri: Uri) {
    viewModelScope.launch(safeCoroutineHandler) {
      val cr = getApplication<Application>().contentResolver
      runCatching {
        cr.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "本地影片"
      runCatching {
        cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
          if (c.moveToFirst()) displayName = c.getString(0) ?: displayName
        }
      }
      val cleanTitle = displayName.substringBeforeLast('.').ifBlank { displayName }
      val ext = displayName.substringAfterLast('.', "").uppercase().take(5).ifBlank { "MP4" }
      val item = VideoItem(
        id = "local_video:${kotlin.math.abs(uri.toString().hashCode())}",
        title = cleanTitle,
        catalogCode = VideoSourceEngine.generateVideoCode(uri.toString()),
        link = uri.toString(),
        sourceId = "local:video",
        sourceName = "本地影片",
        lang = "本地",
        status = "本地文件",
        qualityHint = ext,
        description = "本地导入视频文件：$displayName",
        totalEpisodes = 1,
        isLocal = true,
        localUri = uri.toString(),
        addedAt = System.currentTimeMillis(),
      )
      val next = (listOf(item) + _uiState.value.video.localVideos.filterNot { it.id == item.id })
      repository.saveLocalVideos(next)
      _uiState.update { it.copy(video = it.video.copy(localVideos = next)) }
      showToast("已导入本地影片「$cleanTitle」")
    }
  }

  fun removeLocalVideo(item: VideoItem) {
    viewModelScope.launch(safeCoroutineHandler) {
      val next = _uiState.value.video.localVideos.filterNot { it.id == item.id }
      repository.saveLocalVideos(next)
      _uiState.update { it.copy(video = it.video.copy(localVideos = next)) }
      showToast("已移除「${item.title}」")
    }
  }

  fun updateVideoSearchQuery(query: String) {
    _uiState.update { it.copy(video = it.video.copy(search = it.video.search.copy(query = query))) }
  }

  fun executeVideoSearch(explicitQuery: String? = null) {
    val q = (explicitQuery ?: _uiState.value.video.search.query).trim()
    if (q.isEmpty()) return
    videoSearchJob?.cancel()
    val showNsfw = _uiState.value.settings.showNsfwVideoSources
    val targets = _uiState.value.video.sources.filter {
      it.enabled && it.isSupportedRuntime && (showNsfw || !it.isNsfw)
    }
    val localHits = _uiState.value.video.localVideos.filter { it.title.contains(q, ignoreCase = true) }
    val recents = (listOf(q) + _uiState.value.video.search.recentQueries.filterNot { it == q }).take(20)
    updateSettings { it.copy(videoSearchHistory = recents) }

    _uiState.update { s ->
      s.copy(
        video = s.video.copy(
          search = s.video.search.copy(
            query = q,
            isSearching = targets.isNotEmpty(),
            completedSources = 0,
            totalSources = targets.size,
            results = localHits,
            recentQueries = recents,
            statusHint = if (targets.isEmpty()) "暂无已启用的影视扩展" else "正在检索 0 / ${targets.size} 源…",
          ),
        ),
      )
    }
    if (targets.isEmpty()) return

    videoSearchJob = viewModelScope.launch(safeCoroutineHandler) {
      val collected = localHits.toMutableList()
      val seen = collected.map { "${it.sourceId}|${it.link}" }.toMutableSet()
      var completed = 0
      var lastEmit = 0L
      val watchIds = _uiState.value.video.watchlist.map { it.id }.toSet()

      fun flush(final: Boolean) {
        val snap = collected.map { it.copy(inWatchlist = it.id in watchIds) }
        val hint = if (final) "检索完成 · 共 ${snap.size} 部影片" else "已检索 $completed / ${targets.size} 源 · ${snap.size} 部"
        _uiState.update { s ->
          s.copy(
            video = s.video.copy(
              search = s.video.search.copy(
                isSearching = !final,
                completedSources = completed,
                results = snap,
                statusHint = hint,
              ),
            ),
          )
        }
      }

      try {
        videoEngine.searchAcrossSources(q, targets, maxConcurrency = 4, perSourceTimeoutMs = 12_000L).collect { ev ->
          if (ev is VideoSearchEvent.SourceFinished) {
            completed++
            if (collected.size < 360) {
              ev.items.forEach { it ->
                if (collected.size < 360 && seen.add("${it.sourceId}|${it.link}")) {
                  collected += it
                }
              }
            }
            val now = System.currentTimeMillis()
            if (now - lastEmit >= 260L || completed == targets.size) {
              lastEmit = now
              flush(final = false)
            }
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Throwable) {
        showToast("部分影视源检索超时，已保留已命中结果")
      }
      flush(final = true)
    }
  }

  fun cancelVideoSearch() {
    videoSearchJob?.cancel()
    _uiState.update { s ->
      s.copy(
        video = s.video.copy(
          search = s.video.search.copy(
            isSearching = false,
            statusHint = "已停止 · 当前 ${s.video.search.results.size} 部",
          ),
        ),
      )
    }
  }

  fun removeVideoSearchHistory(keyword: String) {
    val updated = _uiState.value.video.search.recentQueries.filterNot { it == keyword }
    _uiState.update { s -> s.copy(video = s.video.copy(search = s.video.search.copy(recentQueries = updated))) }
    updateSettings { it.copy(videoSearchHistory = updated) }
  }

  fun clearVideoSearchHistory() {
    _uiState.update { s -> s.copy(video = s.video.copy(search = s.video.search.copy(recentQueries = emptyList()))) }
    updateSettings { it.copy(videoSearchHistory = emptyList()) }
    showToast("已清空影视搜索历史")
  }

  fun removeVideoHistoryItem(videoId: String) {
    val updated = _uiState.value.video.history.filterNot { it.id == videoId }
    _uiState.update { s -> s.copy(video = s.video.copy(history = updated)) }
    viewModelScope.launch(safeCoroutineHandler) { repository.saveVideoHistory(updated) }
  }

  fun clearVideoHistory() {
    _uiState.update { s -> s.copy(video = s.video.copy(history = emptyList())) }
    viewModelScope.launch(safeCoroutineHandler) { repository.saveVideoHistory(emptyList()) }
    showToast("已清空观影历史")
  }

  private fun recordVideoBrowseHistory(item: VideoItem) {
    val now = System.currentTimeMillis()
    val stamped = item.copy(lastWatchedAt = now)
    val next = (listOf(stamped) + _uiState.value.video.history.filterNot { it.id == item.id }).take(60)
    _uiState.update { s -> s.copy(video = s.video.copy(history = next)) }
    viewModelScope.launch(safeCoroutineHandler) { repository.saveVideoHistory(next) }
  }

  fun openVideoDetail(item: VideoItem) {
    videoDetailJob?.cancel()
    val v = _uiState.value.video
    val watchHit = v.watchlist.firstOrNull { it.id == item.id }
    val histHit = v.history.firstOrNull { it.id == item.id }
    val resolved = item.copy(
      inWatchlist = watchHit != null || item.inWatchlist,
      lastWatchedAt = histHit?.lastWatchedAt ?: watchHit?.lastWatchedAt ?: item.lastWatchedAt,
      lastEpisodeIndex = histHit?.lastEpisodeIndex ?: watchHit?.lastEpisodeIndex ?: item.lastEpisodeIndex,
      lastEpisodeTitle = histHit?.lastEpisodeTitle ?: watchHit?.lastEpisodeTitle ?: item.lastEpisodeTitle,
      lastPositionMs = histHit?.lastPositionMs ?: watchHit?.lastPositionMs ?: item.lastPositionMs,
      lastDurationMs = histHit?.lastDurationMs ?: watchHit?.lastDurationMs ?: item.lastDurationMs,
    )
    _uiState.update { s ->
      s.copy(
        video = s.video.copy(
          detail = VideoDetailUiState(item = resolved, isLoading = true),
        ),
      )
    }
    recordVideoBrowseHistory(resolved)
    videoDetailJob = viewModelScope.launch(safeCoroutineHandler) {
      val outcome = try {
        val src = if (resolved.isLocal) {
          VideoSource(id = "local:video", name = "本地影片", kind = VideoSourceKind.BUILTIN_OPEN)
        } else {
          _uiState.value.video.sources.firstOrNull { it.id == resolved.sourceId }
            ?: throw IllegalStateException("未找到对应影视扩展（可能已被删除）")
        }
        Result.success(videoEngine.fetchDetail(resolved, src))
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        Result.failure(t)
      }
      if (outcome.isSuccess) {
        val (updated, eps) = outcome.getOrThrow()
        val firstGroup = eps.firstOrNull()?.group.orEmpty()
        _uiState.update { s ->
          val isWatch = s.video.watchlist.any { it.id == updated.id }
          s.copy(
            video = s.video.copy(
              detail = s.video.detail.copy(
                item = updated.copy(
                  inWatchlist = isWatch,
                  lastWatchedAt = resolved.lastWatchedAt,
                  lastEpisodeIndex = resolved.lastEpisodeIndex,
                  lastEpisodeTitle = resolved.lastEpisodeTitle,
                  lastPositionMs = resolved.lastPositionMs,
                  lastDurationMs = resolved.lastDurationMs,
                ),
                episodes = eps,
                selectedGroup = firstGroup,
                isLoading = false,
                error = null,
              ),
            ),
          )
        }
      } else {
        _uiState.update { s ->
          s.copy(
            video = s.video.copy(
              detail = s.video.detail.copy(
                isLoading = false,
                error = outcome.exceptionOrNull()?.message?.take(140) ?: "详情加载失败",
              ),
            ),
          )
        }
      }
    }
  }

  fun toggleVideoWatchlist(item: VideoItem) {
    viewModelScope.launch(safeCoroutineHandler) {
      val cur = _uiState.value.video.watchlist
      val exists = cur.any { it.id == item.id }
      val next = if (exists) cur.filterNot { it.id == item.id }
      else listOf(item.copy(inWatchlist = true, addedAt = System.currentTimeMillis())) + cur
      repository.saveVideoWatchlist(next)
      val ids = next.map { it.id }.toSet()
      _uiState.update { s ->
        s.copy(
          video = s.video.copy(
            watchlist = next,
            feedItems = s.video.feedItems.map { it.copy(inWatchlist = it.id in ids) },
            detail = s.video.detail.copy(
              item = s.video.detail.item?.let { if (it.id == item.id) it.copy(inWatchlist = !exists) else it },
            ),
          ),
        )
      }
      showToast(if (exists) "已移出追番片单" else "已加入追番片单")
    }
  }

  fun toggleVideoEpisodeOrder() {
    _uiState.update { s ->
      s.copy(video = s.video.copy(detail = s.video.detail.copy(reverseOrder = !s.video.detail.reverseOrder)))
    }
  }

  fun selectVideoEpisodeGroup(group: String) {
    _uiState.update { s ->
      s.copy(video = s.video.copy(detail = s.video.detail.copy(selectedGroup = group)))
    }
  }

  fun openVideoPlayer(item: VideoItem, episodes: List<VideoEpisode>, episodeIndex: Int) {
    videoStreamJob?.cancel()
    val safeIdx = episodeIndex.coerceIn(0, (episodes.size - 1).coerceAtLeast(0))
    val resumeMs = if (item.lastEpisodeIndex == safeIdx && item.lastPositionMs > 3_000L &&
      (item.lastDurationMs <= 0L || item.lastPositionMs < item.lastDurationMs - 8_000L)
    ) item.lastPositionMs else 0L
    _uiState.update { s ->
      s.copy(
        video = s.video.copy(
          player = VideoPlayerUiState(
            item = item,
            episodes = episodes,
            currentEpisodeIndex = safeIdx,
            streams = emptyList(),
            currentStreamIndex = 0,
            isResolvingStream = true,
            error = null,
            resumePositionMs = resumeMs,
          ),
        ),
      )
    }
    resolvePlayerStreams(item, episodes, safeIdx)
  }

  fun selectPlayerEpisode(index: Int) {
    val p = _uiState.value.video.player
    val item = p.item ?: return
    if (index !in p.episodes.indices) return
    openVideoPlayer(item.copy(lastPositionMs = 0L), p.episodes, index)
  }

  fun selectPlayerStream(index: Int) {
    _uiState.update { s ->
      val p = s.video.player
      if (index !in p.streams.indices) return@update s
      s.copy(video = s.video.copy(player = p.copy(currentStreamIndex = index, error = null)))
    }
  }

  fun retryPlayerEpisode() {
    val p = _uiState.value.video.player
    val item = p.item ?: return
    if (p.episodes.isEmpty()) return
    _uiState.update { s ->
      s.copy(video = s.video.copy(player = p.copy(isResolvingStream = true, error = null, streams = emptyList())))
    }
    resolvePlayerStreams(item, p.episodes, p.currentEpisodeIndex)
  }

  private fun resolvePlayerStreams(item: VideoItem, episodes: List<VideoEpisode>, epIndex: Int) {
    val ep = episodes.getOrNull(epIndex)
    if (ep == null) {
      _uiState.update { s ->
        s.copy(video = s.video.copy(player = s.video.player.copy(isResolvingStream = false, error = "暂无可播分集")))
      }
      return
    }
    videoStreamJob = viewModelScope.launch(safeCoroutineHandler) {
      val outcome = try {
        val list = if (item.isLocal) {
          listOf(VideoStreamCandidate(url = ep.directStreamUrl ?: ep.url, quality = "本地原画"))
        } else {
          val src = _uiState.value.video.sources.firstOrNull { it.id == item.sourceId }
            ?: throw IllegalStateException("影视扩展不存在")
          videoEngine.fetchVideoStreams(ep, src)
        }
        Result.success(list)
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        Result.failure(t)
      }
      if (outcome.isSuccess) {
        val streams = outcome.getOrThrow()
        _uiState.update { s ->
          s.copy(
            video = s.video.copy(
              player = s.video.player.copy(
                streams = streams,
                currentStreamIndex = 0,
                isResolvingStream = false,
                error = if (streams.isEmpty()) "该扩展未解析到可播放视频流，可尝试切换其他扩展或检查扩展偏好配置（如代理设置）" else null,
              ),
            ),
          )
        }
        if (streams.isNotEmpty()) {
          recordVideoPlaybackProgress(item, epIndex, ep.name, _uiState.value.video.player.resumePositionMs, item.lastDurationMs, force = true)
        }
      } else {
        _uiState.update { s ->
          s.copy(
            video = s.video.copy(
              player = s.video.player.copy(
                isResolvingStream = false,
                error = outcome.exceptionOrNull()?.message?.take(140) ?: "视频流解析失败",
              ),
            ),
          )
        }
      }
    }
  }

  fun recordVideoPlaybackProgress(
    item: VideoItem,
    episodeIndex: Int,
    episodeTitle: String,
    positionMs: Long,
    durationMs: Long,
    force: Boolean = false,
  ) {
    val now = System.currentTimeMillis()
    if (!force && now - lastVideoProgressSaveMs < 5_000L) return
    lastVideoProgressSaveMs = now
    val updated = item.copy(
      lastWatchedAt = now,
      lastEpisodeIndex = episodeIndex,
      lastEpisodeTitle = episodeTitle,
      lastPositionMs = positionMs.coerceAtLeast(0L),
      lastDurationMs = durationMs.coerceAtLeast(0L),
    )
    viewModelScope.launch(safeCoroutineHandler) {
      val v = _uiState.value.video
      val nextHist = (listOf(updated) + v.history.filterNot { it.id == updated.id }).take(60)
      val nextWatch = v.watchlist.map { if (it.id == updated.id) updated.copy(inWatchlist = true) else it }
      repository.saveVideoHistory(nextHist)
      if (v.watchlist.any { it.id == updated.id }) repository.saveVideoWatchlist(nextWatch)
      _uiState.update { s ->
        s.copy(
          video = s.video.copy(
            history = nextHist,
            watchlist = nextWatch,
            detail = s.video.detail.copy(
              item = s.video.detail.item?.let { cur ->
                if (cur.id == updated.id) cur.copy(
                  lastWatchedAt = now,
                  lastEpisodeIndex = episodeIndex,
                  lastEpisodeTitle = episodeTitle,
                  lastPositionMs = positionMs.coerceAtLeast(0L),
                  lastDurationMs = durationMs.coerceAtLeast(0L),
                ) else cur
              },
            ),
          ),
        )
      }
    }
  }

  // endregion

  private fun updateSettings(transform: (ArchiveSettings) -> ArchiveSettings) {
    val next = transform(_uiState.value.settings)
    _uiState.update { it.copy(settings = next) }
    viewModelScope.launch { repository.saveSettings(next) }
  }

  // endregion
}
