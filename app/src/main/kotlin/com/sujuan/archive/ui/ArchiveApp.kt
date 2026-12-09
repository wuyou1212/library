package com.sujuan.archive.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.MediaType
import com.sujuan.archive.data.model.VideoItem
import com.sujuan.archive.data.seed.VideoShowcaseCatalog
import com.sujuan.archive.ui.components.ArchiveGridBackground
import com.sujuan.archive.ui.components.ArchiveTab
import com.sujuan.archive.ui.components.LiquidGlassNavBar
import com.sujuan.archive.ui.screens.AlternativeSourcesSheet
import com.sujuan.archive.ui.screens.BookDetailScreen
import com.sujuan.archive.ui.screens.BookshelfScreen
import com.sujuan.archive.ui.screens.BrowseHistoryScreen
import com.sujuan.archive.ui.screens.ComicReaderScreen
import com.sujuan.archive.ui.screens.DiscoverScreen
import com.sujuan.archive.ui.screens.DiscoverViewTab
import com.sujuan.archive.ui.screens.ExploreCategoryBooksScreen
import com.sujuan.archive.ui.screens.LocalArchiveScreen
import com.sujuan.archive.ui.screens.NovelReaderScreen
import com.sujuan.archive.ui.screens.ProfileScreen
import com.sujuan.archive.ui.screens.SearchScreen
import com.sujuan.archive.ui.screens.SourceAuthWebViewScreen
import com.sujuan.archive.ui.screens.SourceEditorScreen
import com.sujuan.archive.ui.screens.SourceManagerScreen
import com.sujuan.archive.ui.screens.VideoDetailScreen
import com.sujuan.archive.ui.screens.VideoPlayerScreen
import com.sujuan.archive.ui.screens.VideoScreen
import com.sujuan.archive.ui.screens.VideoSearchScreen
import com.sujuan.archive.ui.screens.VideoSourceManagerScreen
import com.sujuan.archive.ui.state.ArchiveViewModel
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType
import com.sujuan.archive.ui.theme.SujuanArchiveTheme

private val ArchiveEaseOutQuart = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

private enum class AuthRetryTarget {
  DISCOVER,
  EXPLORE_FEED,
  BOOK_DETAIL,
  READER,
  SOURCE_MANAGER_SOURCE,
  NONE,
}

private sealed interface OverlayRoute {
  val routeKey: String

  data object Search : OverlayRoute {
    override val routeKey = "search"
  }

  data class SourceManager(val initialTab: Int = 0) : OverlayRoute {
    override val routeKey = "source_manager:$initialTab"
  }

  data class SourceEditor(val sourceUrl: String? = null) : OverlayRoute {
    override val routeKey = "source_editor:${sourceUrl ?: "new"}"
  }

  data class ExploreCategory(val key: String) : OverlayRoute {
    override val routeKey = "explore_category:$key"
  }

  data object BookDetail : OverlayRoute {
    override val routeKey = "book_detail"
  }

  data class Reader(val mediaType: MediaType) : OverlayRoute {
    override val routeKey = "reader:${mediaType.name}"
  }

  data object VideoSearch : OverlayRoute {
    override val routeKey = "video_search"
  }

  data object VideoSourceManager : OverlayRoute {
    override val routeKey = "video_source_manager"
  }

  data object VideoDetail : OverlayRoute {
    override val routeKey = "video_detail"
  }

  data object VideoPlayer : OverlayRoute {
    override val routeKey = "video_player"
  }

  data object BrowseHistory : OverlayRoute {
    override val routeKey = "browse_history"
  }

  data class AuthWebView(
    val url: String,
    val sourceUrl: String?,
    val sourceName: String,
    val reason: String?,
    val retryTarget: AuthRetryTarget,
  ) : OverlayRoute {
    override val routeKey = "auth_webview:$url"
  }
}

/**
 * 图书馆（Library Archive）主应用容器（v1.2.0）。
 * - 8 套低饱和档案主题预设全局联动系统栏深浅色
 * - 底部 4 Tab 切换附带与液态玻璃胶囊方向一致的水平滑动 + 淡入淡出过渡动画
 * - 二级页面栈具备推入/返回视差水平过渡；登录/安全验证 WebView 采用底部弹出过渡
 */
@Composable
fun ArchiveApp(
  viewModel: ArchiveViewModel,
  onPickLocalBookFile: () -> Unit,
  onPickSourceJsonFile: () -> Unit,
  onPickVideoSourceFile: () -> Unit = {},
  onPickLocalVideoFile: () -> Unit = {},
  onRequestStoragePermission: () -> Unit = {},
  onDarkThemeChanged: (Boolean) -> Unit = {},
) {
  val uiState by viewModel.uiState.collectAsState()
  val ttsState by viewModel.ttsState.collectAsState()
  val activePreset = uiState.settings.effectiveThemePreset
  LaunchedEffect(activePreset.isDark) { onDarkThemeChanged(activePreset.isDark) }

  val pagerState = rememberPagerState(
    initialPage = ArchiveTab.DISCOVER.ordinal,
    pageCount = { ArchiveTab.entries.size },
  )
  val scope = rememberCoroutineScope()
  val selectedTab = ArchiveTab.entries[pagerState.currentPage.coerceIn(0, ArchiveTab.entries.lastIndex)]
  LaunchedEffect(pagerState.currentPage, uiState.isInitialized) {
    if (uiState.isInitialized && selectedTab == ArchiveTab.VIDEO) {
      viewModel.ensureVideoFeedLoaded()
    }
  }
  val discoverViewTab = remember(uiState.settings.lastDiscoverViewTab) {
    if (uiState.settings.lastDiscoverViewTab == DiscoverViewTab.SOURCE_SQUARE.name) DiscoverViewTab.SOURCE_SQUARE
    else DiscoverViewTab.SHELF_3D
  }
  val backStack = remember { mutableStateListOf<OverlayRoute>() }
  var isPopping by remember { mutableStateOf(false) }
  val currentOverlay = backStack.lastOrNull()
  var showReaderAltSheet by remember { mutableStateOf(false) }

  @Suppress("DEPRECATION")
  val clipboard = LocalClipboardManager.current

  fun push(route: OverlayRoute) {
    isPopping = false
    backStack.add(route)
  }

  fun pop() {
    if (backStack.isNotEmpty()) {
      isPopping = true
      val popped = backStack.removeAt(backStack.lastIndex)
      // 退出搜索页或详情页时不强杀后台检索/换源任务，让结果在后台跑完并缓存
      if (popped is OverlayRoute.SourceEditor) viewModel.stopDebugSource()
      if (popped is OverlayRoute.Reader) viewModel.stopTts()
    }
  }

  fun openDetail(book: BookItem, knownVariants: List<BookItem> = emptyList()) {
    viewModel.openBookDetail(book, knownVariants = knownVariants)
    if (backStack.lastOrNull() != OverlayRoute.BookDetail) {
      push(OverlayRoute.BookDetail)
    }
  }

  fun openVideoDetail(item: VideoItem) {
    viewModel.openVideoDetail(item)
    if (backStack.lastOrNull() != OverlayRoute.VideoDetail) {
      push(OverlayRoute.VideoDetail)
    }
  }

  fun openAuthWebView(
    url: String,
    sourceUrl: String?,
    sourceName: String,
    reason: String?,
    retryTarget: AuthRetryTarget,
  ) {
    val cleanUrl = url.substringBefore(",{").trim()
    if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
      viewModel.showToast("该书源没有可用的网页地址")
      return
    }
    push(
      OverlayRoute.AuthWebView(
        url = cleanUrl,
        sourceUrl = sourceUrl,
        sourceName = sourceName,
        reason = reason,
        retryTarget = retryTarget,
      ),
    )
  }

  BackHandler(enabled = backStack.isNotEmpty() || (selectedTab == ArchiveTab.VIDEO && uiState.video.folderStack.isNotEmpty())) {
    if (backStack.isNotEmpty()) {
      pop()
    } else {
      viewModel.popVideoFolder()
    }
  }

  SujuanArchiveTheme(themePreset = activePreset) {
    val colors = ArchiveTheme.colors
    val enabledSourceCount = remember(uiState.bookSources) { uiState.bookSources.count { it.enabled } }
    val exploreSources = remember(uiState.bookSources) {
      uiState.bookSources.filter { it.enabled && it.supportsExplore }
    }
    val sourceGroups = remember(uiState.bookSources) {
      listOf("全部分组") + uiState.bookSources
        .filter { it.enabled }
        .flatMap { it.groupsList.ifEmpty { listOf(it.displayGroup) } }
        .distinct()
        .sorted()
        .take(40)
    }
    val sourceWeights = remember(uiState.bookSources) {
      uiState.bookSources.associate { it.bookSourceUrl to it.weight }
    }

    Box(modifier = Modifier.fillMaxSize()) {
      // 主五 Tab 壳层：真实 HorizontalPager 手势滑动 + 液态玻璃胶囊实时 1:1 双向物理联动
      ArchiveGridBackground(showGrid = uiState.settings.showShelfGridLines) {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        ) {
          HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier
              .fillMaxSize()
              .clipToBounds(),
          ) { page ->
            Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
            when (ArchiveTab.entries[page]) {
              ArchiveTab.DISCOVER -> DiscoverScreen(
                activeChannel = uiState.discoverChannel,
                novelState = uiState.novelDiscover,
                comicState = uiState.comicDiscover,
                exploreSources = exploreSources,
                viewMode = uiState.discoverViewMode,
                enabledSourceCount = enabledSourceCount,
                onSelectChannel = viewModel::selectDiscoverChannel,
                onSelectDiscoverSource = viewModel::selectDiscoverSource,
                onSelectCategory = viewModel::setDiscoverCategory,
                onRefresh = viewModel::refreshDiscoverSource,
                onLoadMore = viewModel::loadMoreDiscoverPage,
                onSelectIndex = viewModel::setDiscoverSelectedIndex,
                onToggleViewMode = viewModel::toggleDiscoverViewMode,
                onOpenBook = { openDetail(it) },
                onOpenSearch = { push(OverlayRoute.Search) },
                onOpenSources = { push(OverlayRoute.SourceManager(initialTab = 0)) },
                onDeleteSource = viewModel::deleteSource,
                onResolveSourceCategories = viewModel::getExploreCategoriesCached,
                onOpenExploreCategoryPage = { src, cat ->
                  viewModel.openExploreCategory(src, cat)
                  push(OverlayRoute.ExploreCategory("${src.bookSourceUrl}|${cat.title}"))
                },
                onOpenSourceVerify = { url, srcUrl, name, reason ->
                  val curDiscoverSrcId = if (uiState.discoverChannel == MediaType.COMIC) {
                    uiState.comicDiscover.sourceId
                  } else {
                    uiState.novelDiscover.sourceId
                  }
                  openAuthWebView(
                    url = url,
                    sourceUrl = srcUrl ?: curDiscoverSrcId.takeIf { it.startsWith("http") },
                    sourceName = name,
                    reason = reason,
                    retryTarget = if (discoverViewTab == DiscoverViewTab.SHELF_3D) AuthRetryTarget.DISCOVER else AuthRetryTarget.NONE,
                  )
                },
                sourceCheckResults = uiState.sourceCheckResults,
                externalDiscoverTab = discoverViewTab,
                onDiscoverTabChanged = { viewModel.setDiscoverViewTab(it.name) },
              )
              ArchiveTab.VIDEO -> VideoScreen(
                state = uiState.video,
                showNsfw = uiState.settings.showNsfwVideoSources,
                onSelectSource = viewModel::selectVideoSource,
                onSelectFeedMode = viewModel::setVideoFeedMode,
                onRefresh = viewModel::refreshVideoFeed,
                onLoadMore = viewModel::loadMoreVideoFeed,
                onOpenVideo = ::openVideoDetail,
                onQuickPlayHero = { hero -> openVideoDetail(hero) },
                onToggleWatchlist = viewModel::toggleVideoWatchlist,
                onOpenSearch = { push(OverlayRoute.VideoSearch) },
                onOpenSourceManager = { push(OverlayRoute.VideoSourceManager) },
                onImportLocalVideo = onPickLocalVideoFile,
                onRemoveLocalVideo = viewModel::removeLocalVideo,
                onSelectCategory = viewModel::selectVideoCategory,
                onQuickImportUrl = { u -> viewModel.importVideoSourceFromUrl(u) },
                onTriggerVideoAction = viewModel::triggerVideoAction,
                onSubmitActionDialog = viewModel::submitVideoActionDialog,
                onDismissActionDialog = viewModel::dismissVideoActionDialog,
                onOpenVideoFolder = viewModel::openVideoFolder,
                onPopVideoFolder = viewModel::popVideoFolder,
                onOpenActionWebUrl = { url, title ->
                  openAuthWebView(
                    url = url,
                    sourceUrl = null,
                    sourceName = title.ifBlank { "站点配置" },
                    reason = "完成网页配置或登录后可返回放映室刷新生效",
                    retryTarget = AuthRetryTarget.NONE,
                  )
                },
                customVideoUserAgent = uiState.settings.customVideoUserAgent,
                onSetCustomVideoUserAgent = viewModel::setCustomVideoUserAgent,
                onRequestStoragePermission = onRequestStoragePermission,
              )
              ArchiveTab.BOOKSHELF -> BookshelfScreen(
                books = uiState.shelfBooks,
                historyBooks = uiState.historyBooks,
                category = uiState.shelfCategory,
                mediaFilter = uiState.shelfMediaFilter,
                sortOption = uiState.shelfSort,
                selectedIndex = uiState.shelfSelectedIndex,
                viewMode = uiState.shelfViewMode,
                onSelectCategory = viewModel::setShelfCategory,
                onSelectMediaFilter = viewModel::setShelfMediaFilter,
                onSelectSort = viewModel::setShelfSort,
                onSelectIndex = viewModel::setShelfSelectedIndex,
                onToggleViewMode = viewModel::toggleShelfViewMode,
                onOpenBook = { openDetail(it) },
                onOpenSearch = { push(OverlayRoute.Search) },
              )
              ArchiveTab.LOCAL -> LocalArchiveScreen(
                books = uiState.localBooks,
                category = uiState.localCategory,
                mediaFilter = uiState.localMediaFilter,
                selectedIndex = uiState.localSelectedIndex,
                viewMode = uiState.localViewMode,
                importProgress = uiState.importProgress,
                onSelectCategory = viewModel::setLocalCategory,
                onSelectMediaFilter = viewModel::setLocalMediaFilter,
                onSelectIndex = viewModel::setLocalSelectedIndex,
                onToggleViewMode = viewModel::toggleLocalViewMode,
                onImportFileClick = onPickLocalBookFile,
                onRemoveBook = viewModel::removeLocalBook,
                onOpenBook = { openDetail(it) },
                onOpenSearch = { push(OverlayRoute.Search) },
              )
              ArchiveTab.PROFILE -> ProfileScreen(
                shelfCount = uiState.shelfBooks.size,
                localCount = uiState.localBooks.size,
                totalSourceCount = uiState.bookSources.size,
                enabledSourceCount = enabledSourceCount,
                subscriptionCount = uiState.subscriptions.size,
                settings = uiState.settings,
                onOpenSourcesInstalled = { push(OverlayRoute.SourceManager(initialTab = 0)) },
                onOpenSourcesCurated = { push(OverlayRoute.SourceManager(initialTab = 1)) },
                onOpenVideoSources = { push(OverlayRoute.VideoSourceManager) },
                onOpenBrowseHistory = { push(OverlayRoute.BrowseHistory) },
                bookHistoryCount = uiState.historyBooks.size,
                videoHistoryCount = uiState.video.history.size,
                videoSourceCount = uiState.video.sources.count { it.enabled && it.isSupportedRuntime },
                onImportSourceFile = onPickSourceJsonFile,
                onSelectThemePreset = viewModel::setThemePreset,
                onToggleDarkTheme = viewModel::toggleDarkTheme,
                onToggleGridLines = viewModel::toggleGridLines,
                onSetSearchConcurrency = viewModel::setSearchConcurrency,
                onRestoreBuiltinSources = viewModel::restoreBuiltinSources,
                onExportSourcesCopy = {
                  val raw = viewModel.exportSourcesJson()
                  clipboard.setText(AnnotatedString(raw))
                  viewModel.showToast("已复制 ${uiState.bookSources.size} 个书源 JSON 到剪贴板")
                },
                onReadCrashLog = viewModel::readLastCrashLog,
                onClearCrashLog = viewModel::clearLastCrashLog,
                onShowToast = viewModel::showToast,
              )
            }
            }
          }

          // 底部柔和同色纸面渐隐遮罩
          Box(
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .fillMaxWidth()
              .height(128.dp)
              .background(
                Brush.verticalGradient(
                  colorStops = arrayOf(
                    0.0f to Color.Transparent,
                    0.52f to colors.background.copy(alpha = 0.78f),
                    1.0f to colors.background.copy(alpha = 0.98f),
                  ),
                ),
              ),
          )

          // 悬浮液态半透明玻璃滑动胶囊底部菜单（与 HorizontalPager 实时双向联动）
          val livePagerPos = pagerState.currentPage + pagerState.currentPageOffsetFraction
          LiquidGlassNavBar(
            selectedTab = selectedTab,
            pagerPosition = livePagerPos,
            onScrubTab = { target ->
              scope.launch { pagerState.scrollToPage(target.ordinal) }
            },
            onSelectTab = { target ->
              scope.launch {
                pagerState.animateScrollToPage(
                  page = target.ordinal,
                  animationSpec = tween(290, easing = ArchiveEaseOutQuart),
                )
              }
            },
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .navigationBarsPadding()
              .padding(bottom = ArchiveSpacing.dockBottomPadding),
          )
        }
      }

      // 二级页面浮层（推入/返回方向性视差滑动过渡；WebView 验证页垂直滑入滑出）
      AnimatedContent(
        targetState = currentOverlay,
        contentKey = { it?.routeKey ?: "none" },
        transitionSpec = {
          when {
            targetState is OverlayRoute.AuthWebView -> {
              (slideInVertically(tween(280, easing = ArchiveEaseOutQuart)) { it } + fadeIn(tween(180)))
                .togetherWith(fadeOut(tween(160))).apply {
                  targetContentZIndex = 2f
                }
            }
            initialState is OverlayRoute.AuthWebView -> {
              fadeIn(tween(160))
                .togetherWith(slideOutVertically(tween(240, easing = ArchiveEaseOutQuart)) { it } + fadeOut(tween(180)))
                .apply {
                  targetContentZIndex = 0f
                }
            }
            initialState == null && targetState != null -> {
              (slideInHorizontally(tween(270, easing = ArchiveEaseOutQuart)) { w -> w } + fadeIn(tween(180)))
                .togetherWith(fadeOut(tween(100)))
                .apply { targetContentZIndex = 1f }
            }
            initialState != null && targetState == null -> {
              fadeIn(tween(140))
                .togetherWith(slideOutHorizontally(tween(240, easing = ArchiveEaseOutQuart)) { w -> w } + fadeOut(tween(180)))
                .apply { targetContentZIndex = 0f }
            }
            isPopping -> {
              (slideInHorizontally(tween(250, easing = ArchiveEaseOutQuart)) { w -> -(w * 0.25f).toInt() } + fadeIn(tween(190)))
                .togetherWith(slideOutHorizontally(tween(250, easing = ArchiveEaseOutQuart)) { w -> w } + fadeOut(tween(180)))
                .apply { targetContentZIndex = 0f }
            }
            else -> {
              (slideInHorizontally(tween(270, easing = ArchiveEaseOutQuart)) { w -> w } + fadeIn(tween(180)))
                .togetherWith(slideOutHorizontally(tween(240, easing = ArchiveEaseOutQuart)) { w -> -(w * 0.25f).toInt() } + fadeOut(tween(160)))
                .apply { targetContentZIndex = 1f }
            }
          }
        },
        label = "overlay_route",
      ) { route ->
        when (route) {
          null -> Unit
          OverlayRoute.Search -> SearchScreen(
            state = uiState.search,
            enabledSourceCount = enabledSourceCount,
            availableGroups = sourceGroups,
            showGrid = uiState.settings.showShelfGridLines,
            onQueryChange = viewModel::updateSearchQuery,
            onSearch = viewModel::executeSearch,
            onCancelSearch = viewModel::cancelSearch,
            onSelectMediaFilter = viewModel::setSearchMediaFilter,
            onSelectMatchMode = viewModel::setSearchMatchMode,
            onSelectSortMode = viewModel::setSearchSortMode,
            onToggleAggregate = viewModel::toggleSearchAggregate,
            onToggleOnlyWithCover = viewModel::toggleSearchOnlyWithCover,
            onSelectSourceGroup = viewModel::setSearchSourceGroup,
            onOpenAggregatedBook = { agg -> openDetail(agg.primary, knownVariants = agg.variants) },
            onOpenSourceManager = { push(OverlayRoute.SourceManager(initialTab = 0)) },
            onRemoveSearchHistory = viewModel::removeBookSearchHistory,
            onClearSearchHistory = viewModel::clearBookSearchHistory,
            onBack = ::pop,
          )
          is OverlayRoute.ExploreCategory -> ExploreCategoryBooksScreen(
            state = uiState.exploreFeed,
            showGrid = uiState.settings.showShelfGridLines,
            onOpenBook = { openDetail(it) },
            onLoadMore = viewModel::loadMoreExploreCategory,
            onRefresh = viewModel::refreshExploreCategory,
            onSendTo3DShelf = {
              viewModel.sendExploreCategoryTo3DShelf()
              pop()
            },
            onOpenVerify = { url, name, reason ->
              openAuthWebView(
                url = url,
                sourceUrl = uiState.exploreFeed.source?.bookSourceUrl,
                sourceName = name,
                reason = reason,
                retryTarget = AuthRetryTarget.EXPLORE_FEED,
              )
            },
            onBack = ::pop,
          )
          is OverlayRoute.SourceManager -> SourceManagerScreen(
            sources = uiState.bookSources,
            subscriptions = uiState.subscriptions,
            checkResults = uiState.sourceCheckResults,
            isCheckingAll = uiState.isCheckingSources,
            checkProgress = uiState.checkedSourceProgress,
            importingSubId = uiState.importingSubscriptionId,
            isImportingUrl = uiState.isImportingUrl,
            initialTab = route.initialTab,
            memory = uiState.sourceManagerMemory,
            onUpdateMemory = viewModel::updateSourceManagerMemory,
            showGrid = uiState.settings.showShelfGridLines,
            onCreateSource = { push(OverlayRoute.SourceEditor(sourceUrl = null)) },
            onEditSource = { src -> push(OverlayRoute.SourceEditor(sourceUrl = src.bookSourceUrl)) },
            onVerifySource = { src ->
              val checkRes = uiState.sourceCheckResults[src.bookSourceUrl]
              val target = checkRes?.authUrl?.takeIf { it.startsWith("http") }
                ?: src.loginUrl?.takeIf { it.startsWith("http") }
                ?: src.bookSourceUrl
              openAuthWebView(
                url = target,
                sourceUrl = src.bookSourceUrl,
                sourceName = src.bookSourceName,
                reason = "手动登录或完成站点安全验证后将同步 Cookie 并自动复测",
                retryTarget = AuthRetryTarget.SOURCE_MANAGER_SOURCE,
              )
            },
            onToggleSource = viewModel::toggleSourceEnabled,
            onBatchSetEnabled = viewModel::batchSetSourcesEnabled,
            onDisableBadSources = viewModel::disableFailedOrEmptySources,
            onDeleteSource = viewModel::deleteSource,
            onDeleteSourcesBatch = viewModel::deleteSourcesBatch,
            onDeleteFailedSources = viewModel::deleteFailedSources,
            onCheckAllSources = { targets -> viewModel.checkAllEnabledSources(targets) },
            onCheckSingleSource = viewModel::checkSingleSource,
            onImportUrl = { url -> viewModel.importSourcesFromUrl(url) },
            onImportJsonText = { raw -> viewModel.importSourcesFromRawJson(raw) },
            onImportLocalFile = onPickSourceJsonFile,
            onImportSubscription = viewModel::importSubscription,
            onShowToast = viewModel::showToast,
            onBack = ::pop,
          )
          is OverlayRoute.SourceEditor -> SourceEditorScreen(
            initialSource = route.sourceUrl?.let { viewModel.getSourceByUrl(it) },
            debugState = uiState.sourceDebug,
            onSave = viewModel::saveEditedSource,
            onDelete = viewModel::deleteSource,
            onRunDebug = viewModel::startDebugSource,
            onStopDebug = viewModel::stopDebugSource,
            onOpenVerify = { url, name ->
              openAuthWebView(
                url = url,
                sourceUrl = route.sourceUrl,
                sourceName = name,
                reason = "手动登录或完成安全验证后返回继续调试",
                retryTarget = AuthRetryTarget.NONE,
              )
            },
            onShowToast = viewModel::showToast,
            onBack = ::pop,
          )
          OverlayRoute.BookDetail -> BookDetailScreen(
            state = uiState.detail,
            showGrid = uiState.settings.showShelfGridLines,
            onBack = ::pop,
            onToggleShelf = viewModel::toggleShelf,
            onStartReading = { book, chapters, index ->
              viewModel.openReader(book, chapters, index)
              push(OverlayRoute.Reader(book.mediaType))
            },
            onToggleTocOrder = viewModel::toggleDetailTocOrder,
            onEnsureAlternatives = viewModel::ensureAlternativeSources,
            onRequestAlternatives = { b -> viewModel.searchAlternativeSources(b) },
            onCancelAlternatives = viewModel::cancelAlternativeSearch,
            onToggleAltRelaxed = viewModel::toggleAltRelaxedMatch,
            onToggleAltByAuthor = viewModel::searchAlternativesByAuthor,
            onSwitchSourceBook = { alt -> viewModel.switchToAlternativeSource(alt, reopenReader = false) },
            onEditCurrentSource = { url ->
              if (viewModel.getSourceByUrl(url) != null) {
                push(OverlayRoute.SourceEditor(sourceUrl = url))
              } else {
                viewModel.showToast("未找到该书源")
              }
            },
            onRetryToc = { b -> viewModel.openBookDetail(b, knownVariants = uiState.detail.alternativeSources) },
            onOpenVerify = { url, name, reason ->
              openAuthWebView(
                url = url,
                sourceUrl = uiState.detail.book?.sourceId,
                sourceName = name,
                reason = reason,
                retryTarget = AuthRetryTarget.BOOK_DETAIL,
              )
            },
            settings = uiState.settings,
            availableGroups = sourceGroups,
            sourceWeights = sourceWeights,
            onOpenSourceManager = { push(OverlayRoute.SourceManager(initialTab = 0)) },
            onSetAltCheckAuthor = viewModel::setAltCheckAuthor,
            onSetAltLoadWordCount = viewModel::setAltLoadWordCount,
            onSetAltLoadInfo = viewModel::setAltLoadInfo,
            onSetAltLoadToc = viewModel::setAltLoadToc,
            onSelectAltGroup = viewModel::setAltGroupFilter,
            onAdjustSourceWeight = viewModel::adjustBookSourceWeight,
            onDisableSourceFromAlt = viewModel::disableSourceFromAlternative,
          )
          is OverlayRoute.Reader -> {
            val openReaderSwap = {
              val b = uiState.reader.book
              if (b != null) {
                showReaderAltSheet = true
                viewModel.ensureAlternativeSources(b)
              }
            }
            if (route.mediaType == MediaType.COMIC) {
              ComicReaderScreen(
                state = uiState.reader,
                settings = uiState.settings,
                onSelectChapter = viewModel::selectReaderChapter,
                onSetReadingMode = viewModel::setComicReadingMode,
                onOpenSwitchSource = openReaderSwap,
                onOpenVerify = { url, name, reason ->
                  openAuthWebView(
                    url = url,
                    sourceUrl = uiState.reader.book?.sourceId,
                    sourceName = name,
                    reason = reason,
                    retryTarget = AuthRetryTarget.READER,
                  )
                },
                onRetry = { viewModel.selectReaderChapter(uiState.reader.currentChapterIndex) },
                onBack = ::pop,
              )
            } else {
              NovelReaderScreen(
                state = uiState.reader,
                settings = uiState.settings,
                ttsState = ttsState,
                onSelectChapter = viewModel::selectReaderChapter,
                onSetFontSize = viewModel::setNovelFontSize,
                onSetLineHeight = viewModel::setNovelLineHeight,
                onSetPaddingDp = viewModel::setNovelHorizontalPadding,
                onSetPaperTheme = viewModel::setReaderPaperTheme,
                onStartTts = viewModel::startOrResumeTts,
                onToggleTtsPlayPause = viewModel::toggleTtsPlayPause,
                onStopTts = viewModel::stopTts,
                onTtsPrevParagraph = viewModel::ttsPreviousParagraph,
                onTtsNextParagraph = viewModel::ttsNextParagraph,
                onTtsJumpParagraph = viewModel::ttsJumpToParagraph,
                onSetTtsRate = viewModel::setTtsSpeechRate,
                onSetTtsPitch = viewModel::setTtsPitch,
                onSetTtsAutoNext = viewModel::setTtsAutoNextChapter,
                onSelectTtsVoice = viewModel::selectTtsVoice,
                onSetTtsSleepMinutes = viewModel::setTtsSleepTimer,
                onOpenSwitchSource = openReaderSwap,
                onOpenVerify = { url, name, reason ->
                  openAuthWebView(
                    url = url,
                    sourceUrl = uiState.reader.book?.sourceId,
                    sourceName = name,
                    reason = reason,
                    retryTarget = AuthRetryTarget.READER,
                  )
                },
                onRetry = { viewModel.selectReaderChapter(uiState.reader.currentChapterIndex) },
                onBack = ::pop,
              )
            }
          }
          is OverlayRoute.AuthWebView -> SourceAuthWebViewScreen(
            url = route.url,
            sourceName = route.sourceName,
            reason = route.reason,
            sourceComment = viewModel.getCommentForSource(route.sourceUrl),
            customUserAgent = viewModel.getUserAgentForSource(route.sourceUrl),
            onClearCookies = viewModel::clearSiteCookies,
            onComplete = { finalUrl ->
              val urls = listOfNotNull(route.url, finalUrl, route.sourceUrl).toTypedArray()
              viewModel.syncWebViewCookies(*urls, sourceUrl = route.sourceUrl)
              pop()
              when (route.retryTarget) {
                AuthRetryTarget.DISCOVER -> viewModel.refreshDiscoverSource()
                AuthRetryTarget.EXPLORE_FEED -> viewModel.refreshExploreCategory()
                AuthRetryTarget.BOOK_DETAIL -> uiState.detail.book?.let { b ->
                  viewModel.openBookDetail(b, knownVariants = uiState.detail.alternativeSources)
                }
                AuthRetryTarget.READER -> viewModel.selectReaderChapter(uiState.reader.currentChapterIndex)
                AuthRetryTarget.SOURCE_MANAGER_SOURCE -> viewModel.checkSourceByUrl(route.sourceUrl)
                AuthRetryTarget.NONE -> Unit
              }
            },
            onClose = ::pop,
          )
          OverlayRoute.VideoSearch -> VideoSearchScreen(
            state = uiState.video.search,
            enabledSourceCount = uiState.video.sources.count {
              it.enabled && it.isSupportedRuntime && (uiState.settings.showNsfwVideoSources || !it.isNsfw)
            },
            showGrid = uiState.settings.showShelfGridLines,
            onQueryChange = viewModel::updateVideoSearchQuery,
            onSearch = viewModel::executeVideoSearch,
            onCancelSearch = viewModel::cancelVideoSearch,
            onOpenVideo = ::openVideoDetail,
            onOpenSourceManager = { push(OverlayRoute.VideoSourceManager) },
            onRemoveSearchHistory = viewModel::removeVideoSearchHistory,
            onClearSearchHistory = viewModel::clearVideoSearchHistory,
            onBack = ::pop,
          )
          OverlayRoute.BrowseHistory -> BrowseHistoryScreen(
            bookHistory = uiState.historyBooks,
            videoHistory = uiState.video.history,
            showGrid = uiState.settings.showShelfGridLines,
            onOpenBook = { openDetail(it) },
            onOpenVideo = ::openVideoDetail,
            onRemoveBook = viewModel::removeBookHistoryItem,
            onRemoveVideo = viewModel::removeVideoHistoryItem,
            onClearBooks = viewModel::clearBookHistory,
            onClearVideos = viewModel::clearVideoHistory,
            onBack = ::pop,
          )
          OverlayRoute.VideoSourceManager -> VideoSourceManagerScreen(
            state = uiState.video,
            showNsfw = uiState.settings.showNsfwVideoSources,
            showGrid = uiState.settings.showShelfGridLines,
            customUserAgent = uiState.settings.customVideoUserAgent,
            onSetCustomUserAgent = viewModel::setCustomVideoUserAgent,
            onImportUrl = { u -> viewModel.importVideoSourceFromUrl(u) },
            onImportRawText = { raw -> viewModel.importVideoSourceFromRaw(raw) },
            onImportLocalFile = onPickVideoSourceFile,
            onSyncRepo = viewModel::syncVideoRepo,
            onRemoveRepo = viewModel::removeVideoRepo,
            onToggleSource = viewModel::toggleVideoSourceEnabled,
            onSelectSourceAndBrowse = { srcId ->
              viewModel.selectVideoSource(srcId)
              scope.launch { pagerState.scrollToPage(ArchiveTab.VIDEO.ordinal) }
              backStack.clear()
            },
            onRefreshSourceCode = viewModel::refreshVideoExtensionCode,
            onPrefetchAll = viewModel::prefetchAllVideoExtensions,
            onDeleteSource = viewModel::deleteVideoSource,
            onToggleShowNsfw = viewModel::toggleShowNsfwVideoSources,
            onOpenPrefs = viewModel::openVideoSourcePreferences,
            onClosePrefs = viewModel::closeVideoSourcePreferences,
            onSavePref = { srcId, k, v -> viewModel.updateVideoSourcePreference(srcId, k, v) },
            onBack = ::pop,
          )
          OverlayRoute.VideoDetail -> VideoDetailScreen(
            state = uiState.video.detail,
            showGrid = uiState.settings.showShelfGridLines,
            onBack = ::pop,
            onToggleWatchlist = viewModel::toggleVideoWatchlist,
            onSelectGroup = viewModel::selectVideoEpisodeGroup,
            onToggleOrder = viewModel::toggleVideoEpisodeOrder,
            onPlayEpisode = { vItem, eps, idx ->
              viewModel.openVideoPlayer(vItem, eps, idx)
              push(OverlayRoute.VideoPlayer)
            },
            onRetry = viewModel::openVideoDetail,
            onSearchAlternatives = { q ->
              viewModel.executeVideoSearch(q)
              push(OverlayRoute.VideoSearch)
            },
          )
          OverlayRoute.VideoPlayer -> VideoPlayerScreen(
            state = uiState.video.player,
            httpClient = viewModel.videoHttpClient(),
            defaultSpeed = uiState.settings.videoDefaultSpeed,
            autoPlayNext = uiState.settings.videoAutoPlayNext,
            skipIntroSec = uiState.settings.videoSkipIntroSec,
            skipOutroSec = uiState.settings.videoSkipOutroSec,
            onSelectEpisode = viewModel::selectPlayerEpisode,
            onSelectStream = viewModel::selectPlayerStream,
            onRetry = viewModel::retryPlayerEpisode,
            onSpeedChanged = viewModel::setVideoDefaultSpeed,
            onToggleAutoPlayNext = viewModel::toggleVideoAutoPlayNext,
            onSkipIntroChanged = viewModel::setVideoSkipIntroSec,
            onSkipOutroChanged = viewModel::setVideoSkipOutroSec,
            onToggleWatchlist = viewModel::toggleVideoWatchlist,
            onSearchAlternatives = { q ->
              viewModel.executeVideoSearch(q)
              push(OverlayRoute.VideoSearch)
            },
            onSaveProgress = { vItem, idx, title, pos, dur, force ->
              viewModel.recordVideoPlaybackProgress(vItem, idx, title, pos, dur, force)
            },
            onBack = ::pop,
          )
        }
      }

      // 阅读器内快捷换源抽屉（完整 Legado 8 项菜单 + 后台缓存）
      val readerBook = uiState.reader.book
      if (showReaderAltSheet && readerBook != null) {
        AlternativeSourcesSheet(
          book = readerBook,
          state = uiState.detail,
          settings = uiState.settings,
          availableGroups = sourceGroups,
          sourceWeights = sourceWeights,
          onDismiss = { showReaderAltSheet = false },
          onStop = viewModel::cancelAlternativeSearch,
          onRefresh = { viewModel.searchAlternativeSources(readerBook) },
          onToggleRelaxed = { viewModel.toggleAltRelaxedMatch(readerBook) },
          onToggleByAuthor = { viewModel.searchAlternativesByAuthor(readerBook) },
          onOpenSourceManager = {
            showReaderAltSheet = false
            push(OverlayRoute.SourceManager(initialTab = 0))
          },
          onSetCheckAuthor = { viewModel.setAltCheckAuthor(it, readerBook) },
          onSetLoadWordCount = { viewModel.setAltLoadWordCount(it, readerBook) },
          onSetLoadInfo = { viewModel.setAltLoadInfo(it, readerBook) },
          onSetLoadToc = { viewModel.setAltLoadToc(it, readerBook) },
          onSelectGroup = { viewModel.setAltGroupFilter(it, readerBook) },
          onAdjustWeight = viewModel::adjustBookSourceWeight,
          onDisableSource = viewModel::disableSourceFromAlternative,
          onEditSource = { srcUrl ->
            showReaderAltSheet = false
            if (viewModel.getSourceByUrl(srcUrl) != null) {
              push(OverlayRoute.SourceEditor(sourceUrl = srcUrl))
            }
          },
          onSelectCandidate = { candidate ->
            showReaderAltSheet = false
            viewModel.switchToAlternativeSource(candidate, reopenReader = true)
          },
        )
      }

      // 克制单色全局轻提示（居于底部安全区/胶囊导航上方，绝不遮挡任何顶栏标题）
      AnimatedVisibility(
        visible = uiState.toastMessage != null,
        enter = fadeIn(tween(150)) + slideInVertically { it / 2 },
        exit = fadeOut(tween(150)) + slideOutVertically { it / 2 },
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .navigationBarsPadding()
          .padding(
            bottom = if (currentOverlay == null) 98.dp else 28.dp,
            start = 24.dp,
            end = 24.dp,
          ),
      ) {
        val msg = uiState.toastMessage.orEmpty()
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(colors.primaryButtonBg.copy(alpha = 0.94f))
            .border(0.75.dp, colors.hairline, RoundedCornerShape(10.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
          Text(text = msg, style = ArchiveType.caption, color = colors.primaryButtonFg)
        }
      }
    }
  }
}
