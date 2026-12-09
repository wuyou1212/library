package com.sujuan.archive.ui.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.engine.TtsUiState
import com.sujuan.archive.data.engine.TtsVoiceOption
import com.sujuan.archive.data.model.AggregatedSearchBook
import com.sujuan.archive.data.model.ArchiveSettings
import com.sujuan.archive.data.model.ArchiveThemePreset
import com.sujuan.archive.data.model.BookSortOption
import com.sujuan.archive.data.model.CatalogViewMode
import com.sujuan.archive.data.model.ChapterContent
import com.sujuan.archive.data.model.ChapterItem
import com.sujuan.archive.data.model.ExploreCategory
import com.sujuan.archive.data.model.LegadoBookSource
import com.sujuan.archive.data.model.LocalImportProgress
import com.sujuan.archive.data.model.MediaFilter
import com.sujuan.archive.data.model.MediaType
import com.sujuan.archive.data.model.ReaderPaperTheme
import com.sujuan.archive.data.model.SourceCheckResult
import com.sujuan.archive.data.model.SourceHealthState
import com.sujuan.archive.data.model.SourceSubscription
import com.sujuan.archive.data.model.VideoAspectMode
import com.sujuan.archive.data.model.VideoCategory
import com.sujuan.archive.data.model.VideoRepoRecord
import com.sujuan.archive.data.model.VideoSource
import com.sujuan.archive.data.model.VideoSourceKind
import com.sujuan.archive.data.seed.ShowcaseCatalog
import com.sujuan.archive.data.seed.VideoShowcaseCatalog
import com.sujuan.archive.ui.components.ArchiveGridBackground
import com.sujuan.archive.ui.components.ArchiveTab
import com.sujuan.archive.ui.components.LiquidGlassNavBar
import com.sujuan.archive.ui.components.VideoPosterImage
import com.sujuan.archive.ui.screens.BookshelfScreen
import com.sujuan.archive.ui.screens.DiscoverScreen
import com.sujuan.archive.ui.screens.DiscoverViewTab
import com.sujuan.archive.ui.screens.ExploreCategoryBooksScreen
import com.sujuan.archive.ui.screens.LocalArchiveScreen
import com.sujuan.archive.ui.screens.NovelReaderScreen
import com.sujuan.archive.ui.screens.ProfileScreen
import com.sujuan.archive.ui.screens.VideoPlayerControlsOverlay
import com.sujuan.archive.ui.screens.VideoScreen
import com.sujuan.archive.ui.screens.VideoSourceManagerScreen
import com.sujuan.archive.ui.state.VideoUiState
import com.sujuan.archive.ui.screens.SearchScreen
import com.sujuan.archive.ui.screens.SourceEditorScreen
import com.sujuan.archive.ui.screens.SourceManagerScreen
import com.sujuan.archive.ui.state.DISCOVER_BUILTIN_SOURCE_ID
import com.sujuan.archive.ui.state.DiscoverChannelState
import com.sujuan.archive.ui.state.ExploreFeedUiState
import com.sujuan.archive.ui.state.ReaderUiState
import com.sujuan.archive.ui.state.SearchUiState
import com.sujuan.archive.ui.state.SourceDebugUiState
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType
import com.sujuan.archive.ui.theme.SujuanArchiveTheme

@Composable
private fun BottomDockFade(modifier: Modifier = Modifier) {
  val bg = ArchiveTheme.colors.background
  Box(
    modifier = modifier
      .fillMaxWidth()
      .height(124.dp)
      .background(
        Brush.verticalGradient(
          colorStops = arrayOf(
            0.0f to Color.Transparent,
            0.52f to bg.copy(alpha = 0.78f),
            1.0f to bg.copy(alpha = 0.98f),
          ),
        ),
      ),
  )
}

/**
 * 预览 1：发现页（图书馆 · 素纸炭墨 · 立体展架 + 快捷分类胶囊 + 液态玻璃底栏）
 */
@Preview(name = "Discover Light", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun DiscoverLightPreview() {
  val mockExplore = List(68) {
    LegadoBookSource("https://s$it.test", "源$it", "小说", 0, exploreUrl = "热门::/hot")
  }
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.PAPER_MONO) {
    ArchiveGridBackground(showGrid = true) {
      Box(modifier = Modifier.fillMaxSize().padding(top = 24.dp)) {
        DiscoverScreen(
          activeChannel = MediaType.NOVEL,
          novelState = DiscoverChannelState(
            sourceId = DISCOVER_BUILTIN_SOURCE_ID,
            sourceName = "图书馆小说源",
            category = "总人气",
            books = ShowcaseCatalog.initialBooks.filter { it.mediaType == MediaType.NOVEL },
            selectedIndex = 1,
          ),
          comicState = DiscoverChannelState(
            sourceId = DISCOVER_BUILTIN_SOURCE_ID,
            sourceName = "图书馆漫画源",
            category = "热门漫画",
            books = ShowcaseCatalog.initialBooks.filter { it.mediaType == MediaType.COMIC },
            selectedIndex = 0,
          ),
          exploreSources = mockExplore,
          viewMode = CatalogViewMode.GRID,
          enabledSourceCount = 255,
          onSelectChannel = {},
          onSelectDiscoverSource = {},
          onSelectCategory = {},
          onRefresh = {},
          onLoadMore = {},
          onSelectIndex = {},
          onToggleViewMode = {},
          onOpenBook = {},
          onOpenSearch = {},
          onOpenSources = {},
        )
        BottomDockFade(modifier = Modifier.align(Alignment.BottomCenter))
        LiquidGlassNavBar(
          selectedTab = ArchiveTab.DISCOVER,
          onSelectTab = {},
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = ArchiveSpacing.xl),
        )
      }
    }
  }
}

/**
 * 预览 2：书源广场（复刻参考视频手风琴展开分类 + layout_flexBasisPercent 胶囊网格）
 */
@Preview(name = "Discover Square", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun DiscoverSquarePreview() {
  val sampleSources = listOf(
    LegadoBookSource("https://midu.test", "米读小说（优+）", "精选,小说", 0, exploreUrl = "热门::/hot"),
    LegadoBookSource("https://daocao.test", "稻草书屋", "小说", 0, exploreUrl = "排行::/rank"),
    LegadoBookSource("https://biquy.test", "笔趣Y", "小说", 0, exploreUrl = "玄幻::/xh"),
    LegadoBookSource("https://waman.test", "蛙漫漫画", "漫画,日韩", 2, loginUrl = "https://waman.test/login", exploreUrl = "全部::/all"),
    LegadoBookSource("https://api.mangadex.org", "MangaDex 漫画库", "漫画,内置直连", 2, builtinAdapter = "mangadex"),
  )
  val expandedCats = listOf(
    ExploreCategory("全部分类", "", basisPercent = 1f, isHeader = true),
    ExploreCategory("全部", "/all", basisPercent = 0.5f),
    ExploreCategory("国内", "/cn", basisPercent = 0.5f),
    ExploreCategory("日本", "/jp", basisPercent = 0.5f),
    ExploreCategory("韩国", "/kr", basisPercent = 0.5f),
    ExploreCategory("全部", "/t/0", basisPercent = 0.33f),
    ExploreCategory("热血", "/t/1", basisPercent = 0.33f),
    ExploreCategory("玄幻", "/t/2", basisPercent = 0.33f),
    ExploreCategory("都市", "/t/3", basisPercent = 0.33f),
    ExploreCategory("言情", "/t/4", basisPercent = 0.33f),
    ExploreCategory("校园", "/t/5", basisPercent = 0.33f),
    ExploreCategory("治愈", "/t/6", basisPercent = 0.33f),
    ExploreCategory("冒险", "/t/7", basisPercent = 0.33f),
    ExploreCategory("奇幻", "/t/8", basisPercent = 0.33f),
  )
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.CHARCOAL_INK) {
    ArchiveGridBackground(showGrid = true) {
      Box(modifier = Modifier.fillMaxSize().padding(top = 24.dp)) {
        DiscoverScreen(
          activeChannel = MediaType.COMIC,
          novelState = DiscoverChannelState(
            sourceId = DISCOVER_BUILTIN_SOURCE_ID,
            sourceName = "米读小说",
            category = "热门",
            books = ShowcaseCatalog.initialBooks,
          ),
          comicState = DiscoverChannelState(
            sourceId = DISCOVER_BUILTIN_SOURCE_ID,
            sourceName = "蛙漫漫画",
            category = "全部",
            books = ShowcaseCatalog.initialBooks,
          ),
          exploreSources = sampleSources,
          viewMode = CatalogViewMode.GRID,
          enabledSourceCount = 255,
          onSelectChannel = {},
          onSelectDiscoverSource = {},
          onSelectCategory = {},
          onRefresh = {},
          onLoadMore = {},
          onSelectIndex = {},
          onToggleViewMode = {},
          onOpenBook = {},
          onOpenSearch = {},
          onOpenSources = {},
          onResolveSourceCategories = { expandedCats },
          initialDiscoverTab = DiscoverViewTab.SOURCE_SQUARE,
          initialExpandedSourceUrl = "https://waman.test",
        )
        BottomDockFade(modifier = Modifier.align(Alignment.BottomCenter))
        LiquidGlassNavBar(
          selectedTab = ArchiveTab.DISCOVER,
          onSelectTab = {},
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = ArchiveSpacing.xl),
        )
      }
    }
  }
}

/**
 * 预览 3：独立分类榜单页（青瓷松烟主题 · 玄幻富信息书单流 + 置入展架）
 */
@Preview(name = "Explore Category Feed", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun ExploreCategoryBooksPreview() {
  val src = LegadoBookSource("https://biquy.test", "笔趣Y", "小说", 0)
  val cat = ExploreCategory("玄幻", "/xuanhuan/{{page}}")
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.SAGE_STUDIO) {
    ExploreCategoryBooksScreen(
      state = ExploreFeedUiState(
        source = src,
        category = cat,
        books = ShowcaseCatalog.initialBooks.take(5),
        page = 1,
        isLoading = false,
        hasMore = true,
      ),
      showGrid = true,
      onOpenBook = {},
      onLoadMore = {},
      onRefresh = {},
      onSendTo3DShelf = {},
      onOpenVerify = { _, _, _ -> },
      onBack = {},
    )
  }
}

/**
 * 预览 4：我的页 8 套低饱和档案主题可视化色卡选择器（旧书宣纸主题）
 */
@Preview(name = "Theme Picker Warm Linen", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun ThemePickerWarmLinenPreview() {
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.WARM_LINEN) {
    ArchiveGridBackground(showGrid = true) {
      Box(modifier = Modifier.fillMaxSize().padding(top = 24.dp)) {
        ProfileScreen(
          shelfCount = 12,
          localCount = 4,
          totalSourceCount = 255,
          enabledSourceCount = 186,
          subscriptionCount = 11,
          settings = ArchiveSettings(themePreset = ArchiveThemePreset.WARM_LINEN),
          onOpenSourcesInstalled = {},
          onOpenSourcesCurated = {},
          onImportSourceFile = {},
          onToggleDarkTheme = {},
          onToggleGridLines = {},
          onRestoreBuiltinSources = {},
          onExportSourcesCopy = {},
        )
        BottomDockFade(modifier = Modifier.align(Alignment.BottomCenter))
        LiquidGlassNavBar(
          selectedTab = ArchiveTab.PROFILE,
          onSelectTab = {},
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = ArchiveSpacing.xl),
        )
      }
    }
  }
}

/**
 * 预览 5：发现页（子夜靛蓝主题 + 液态玻璃胶囊自适应染色）
 */
@Preview(name = "Discover Midnight Theme", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun DiscoverMidnightPreview() {
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.MIDNIGHT_PRUSSIAN) {
    ArchiveGridBackground(showGrid = true) {
      Box(modifier = Modifier.fillMaxSize().padding(top = 24.dp)) {
        DiscoverScreen(
          activeChannel = MediaType.COMIC,
          novelState = DiscoverChannelState(
            sourceId = DISCOVER_BUILTIN_SOURCE_ID,
            sourceName = "起点",
            category = "总人气",
            books = ShowcaseCatalog.initialBooks,
          ),
          comicState = DiscoverChannelState(
            sourceId = DISCOVER_BUILTIN_SOURCE_ID,
            sourceName = "MangaDex",
            category = "总人气",
            books = ShowcaseCatalog.initialBooks,
            selectedIndex = 5,
          ),
          exploreSources = List(68) {
            LegadoBookSource("https://s$it.test", "源$it", "漫画", 2, exploreUrl = "热门::/hot")
          },
          viewMode = CatalogViewMode.GRID,
          enabledSourceCount = 255,
          onSelectChannel = {},
          onSelectDiscoverSource = {},
          onSelectCategory = {},
          onRefresh = {},
          onLoadMore = {},
          onSelectIndex = {},
          onToggleViewMode = {},
          onOpenBook = {},
          onOpenSearch = {},
          onOpenSources = {},
        )
        BottomDockFade(modifier = Modifier.align(Alignment.BottomCenter))
        LiquidGlassNavBar(
          selectedTab = ArchiveTab.DISCOVER,
          onSelectTab = {},
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = ArchiveSpacing.xl),
        )
      }
    }
  }
}

/**
 * 预览 6：小说阅读器 TTS 语音朗读态（当前段高亮 + 展开式单色听书控制面板）
 */
@Preview(name = "Novel Reader TTS", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun NovelReaderTtsPreview() {
  val book = ShowcaseCatalog.initialBooks[0]
  val paras = listOf(
    "八月的正午像一张被烫平的描图纸，风穿过旧校舍天台的铁栏杆，带着远处太平洋潮湿的盐味。",
    "水泽把那台黄铜折射望远镜重新校准了零点五度，目镜边缘映出积雨云滚烫的银边。",
    "「你看，只要在云层撕开的第三秒按下快门，白昼星就会留在底片上。」她没有抬头，手指轻轻敲了两下三脚架。",
    "笔记本上已经密密麻麻记满了三十七组经纬度，每一页边角都盖着一枚极小的方形日期印章。",
  )
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.WARM_LINEN) {
    NovelReaderScreen(
      state = ReaderUiState(
        book = book,
        chapters = listOf(
          ChapterItem(0, "第 1 章 · 八月正午的黄铜镜筒"),
          ChapterItem(1, "第 2 章 · 云隙三秒"),
        ),
        currentChapterIndex = 0,
        content = ChapterContent("第 1 章 · 八月正午的黄铜镜筒", paragraphs = paras),
      ),
      settings = ArchiveSettings(readerPaperTheme = ReaderPaperTheme.WARM),
      ttsState = TtsUiState(
        isActive = true,
        isPlaying = true,
        isReady = true,
        currentParagraphIndex = 2,
        totalParagraphs = paras.size,
        speechRate = 1.25f,
        pitch = 1.0f,
        autoNextChapter = true,
        sleepMinutesSelected = 30,
        sleepRemainingSeconds = 1645,
        availableVoices = listOf(TtsVoiceOption("zh-cn-1", "普通话 · 晓雅", "离线")),
      ),
      onSelectChapter = {},
      onSetFontSize = {},
      onSetLineHeight = {},
      onSetPaddingDp = {},
      onSetPaperTheme = {},
      onOpenSwitchSource = {},
      onRetry = {},
      onBack = {},
      initialShowTtsPanel = true,
    )
  }
}

/**
 * 预览 7：仿 Legado 六标签可视化书源编辑器（深色）
 */
@Preview(name = "Source Editor Dark", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun SourceEditorDarkPreview() {
  val sample = LegadoBookSource(
    bookSourceUrl = "https://yiduzkk.com",
    bookSourceName = "易读",
    bookSourceGroup = "精选,小说",
    bookSourceType = 0,
    bookSourceComment = "阅读后面的章节需要登录\n章节无标题，通过下一页重新合并排序",
    loginUrl = "https://yiduzkk.com/login.html",
    enabled = true,
    enabledExplore = true,
    enabledCookieJar = true,
  )
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.CHARCOAL_INK) {
    SourceEditorScreen(
      initialSource = sample,
      debugState = SourceDebugUiState(),
      onSave = { _, _ -> },
      onDelete = {},
      onRunDebug = { _, _ -> },
      onStopDebug = {},
      onShowToast = {},
      onBack = {},
    )
  }
}
/**
 * 预览 8：全网智能聚合搜索页
 */
@Preview(name = "Search Aggregated", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun SearchAggregatedPreview() {
  val b1 = ShowcaseCatalog.initialBooks[0].copy(title = "异常生物见闻录", author = "远瞳", sourceName = "快眼看书")
  val b2 = ShowcaseCatalog.initialBooks[4].copy(title = "异常生物收容所", author = "街景听夜", coverDrawableName = null, sourceName = "全本小说")
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.PAPER_MONO) {
    SearchScreen(
      state = SearchUiState(
        query = "异常生物见闻录",
        rawTotalCount = 639,
        filteredOutNoiseCount = 612,
        statusHint = "检索完成 · 2 部作品（已过滤 612 条无关推荐）",
        aggregatedResults = listOf(
          AggregatedSearchBook("1", b1, List(14) { b1 }, 1040),
          AggregatedSearchBook("2", b2, List(3) { b2 }, 410),
        ),
      ),
      enabledSourceCount = 255,
      availableGroups = listOf("全部分组", "小说", "漫画", "轻小说"),
      showGrid = true,
      onQueryChange = {},
      onSearch = {},
      onCancelSearch = {},
      onSelectMediaFilter = {},
      onSelectMatchMode = {},
      onSelectSortMode = {},
      onToggleAggregate = {},
      onToggleOnlyWithCover = {},
      onSelectSourceGroup = {},
      onOpenAggregatedBook = {},
      onOpenSourceManager = {},
      onBack = {},
    )
  }
}

/**
 * 预览 9：书架单册居中态
 */
@Preview(name = "Bookshelf Single", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun BookshelfSinglePreview() {
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.PAPER_MONO) {
    ArchiveGridBackground(showGrid = true) {
      Box(modifier = Modifier.fillMaxSize().padding(top = 24.dp)) {
        BookshelfScreen(
          books = listOf(ShowcaseCatalog.initialBooks[2].copy(shelfGroup = "未分类")),
          historyBooks = emptyList(),
          category = "未分类",
          mediaFilter = MediaFilter.ALL,
          sortOption = BookSortOption.RECENT_READ,
          selectedIndex = 0,
          viewMode = CatalogViewMode.GRID,
          onSelectCategory = {},
          onSelectMediaFilter = {},
          onSelectSort = {},
          onSelectIndex = {},
          onToggleViewMode = {},
          onOpenBook = {},
          onOpenSearch = {},
        )
        BottomDockFade(modifier = Modifier.align(Alignment.BottomCenter))
        LiquidGlassNavBar(
          selectedTab = ArchiveTab.BOOKSHELF,
          onSelectTab = {},
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = ArchiveSpacing.xl),
        )
      }
    }
  }
}

/**
 * 预览 10：本地双册错落态 + 细线导入进度条
 */
@Preview(name = "Local Duo", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun LocalDuoPreview() {
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.PAPER_MONO) {
    ArchiveGridBackground(showGrid = true) {
      Box(modifier = Modifier.fillMaxSize().padding(top = 24.dp)) {
        LocalArchiveScreen(
          books = ShowcaseCatalog.initialLocalSamples,
          category = "全部书籍",
          mediaFilter = MediaFilter.ALL,
          selectedIndex = 1,
          viewMode = CatalogViewMode.LIST,
          importProgress = LocalImportProgress(isImporting = true, message = "正在导入书籍", progress = 0.68f),
          onSelectCategory = {},
          onSelectMediaFilter = {},
          onSelectIndex = {},
          onToggleViewMode = {},
          onImportFileClick = {},
          onRemoveBook = {},
          onOpenBook = {},
          onOpenSearch = {},
        )
        BottomDockFade(modifier = Modifier.align(Alignment.BottomCenter))
        LiquidGlassNavBar(
          selectedTab = ArchiveTab.LOCAL,
          onSelectTab = {},
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = ArchiveSpacing.xl),
        )
      }
    }
  }
}

/**
 * 预览 11：底部液态半透明玻璃胶囊物理状态
 */
@Preview(name = "Liquid Glass Capsule States", widthDp = 392, heightDp = 560, showBackground = true)
@Composable
fun LiquidGlassCapsuleStatesPreview() {
  Column(modifier = Modifier.fillMaxSize()) {
    SujuanArchiveTheme(themePreset = ArchiveThemePreset.PAPER_MONO) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .background(ArchiveTheme.colors.background)
          .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Text("Light · Resting", style = ArchiveType.indexMeta, color = ArchiveTheme.colors.inkMuted)
        LiquidGlassNavBar(selectedTab = ArchiveTab.DISCOVER, onSelectTab = {})
        Text("Light · Sliding right", style = ArchiveType.indexMeta, color = ArchiveTheme.colors.inkMuted)
        LiquidGlassNavBar(selectedTab = ArchiveTab.BOOKSHELF, onSelectTab = {}, previewStretchBias = 0.85f)
        Text("Light · Sliding left", style = ArchiveType.indexMeta, color = ArchiveTheme.colors.inkMuted)
        LiquidGlassNavBar(selectedTab = ArchiveTab.LOCAL, onSelectTab = {}, previewStretchBias = -0.85f)
      }
    }
    SujuanArchiveTheme(themePreset = ArchiveThemePreset.MIDNIGHT_PRUSSIAN) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f)
          .background(ArchiveTheme.colors.background)
          .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Text("Midnight · 360° rim highlight", style = ArchiveType.indexMeta, color = ArchiveTheme.colors.inkMuted)
        Spacer(modifier = Modifier.height(14.dp))
        LiquidGlassNavBar(selectedTab = ArchiveTab.BOOKSHELF, onSelectTab = {}, previewStretchBias = 0.55f)
      }
    }
  }
}

/**
 * 预览 12：书源管理页
 */
@Preview(name = "Curated Sources", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun SourceManagerCuratedPreview() {
  val sampleSources = listOf(
    LegadoBookSource("https://api.mangadex.org", "MangaDex 漫画库", "漫画,内置直连", 2, builtinAdapter = "mangadex"),
    LegadoBookSource("https://zh.wikisource.org", "中文维基文库", "小说,公版", 0, builtinAdapter = "wikisource"),
  )
  val sampleSubs = listOf(
    SourceSubscription(
      id = "xiu2",
      name = "XIU2 精品书源合集",
      maintainer = "XIU2 / yuedu",
      category = "综合精品",
      mediaScope = "小说",
      description = "社区长期高频维护，每日自动抓取清洗并剔除失效源，支持直链一键覆盖更新。",
      url = "https://xiu2.github.io/yuedu/shuyuan",
      directJson = true,
      estimatedCount = "约 120+ 清洗源",
    ),
  )
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.PAPER_MONO) {
    SourceManagerScreen(
      sources = sampleSources,
      subscriptions = sampleSubs,
      checkResults = emptyMap(),
      isCheckingAll = false,
      checkProgress = 0 to 0,
      importingSubId = null,
      isImportingUrl = false,
      initialTab = 1,
      onCreateSource = {},
      onEditSource = {},
      onToggleSource = {},
      onBatchSetEnabled = { _, _ -> },
      onDisableBadSources = {},
      onDeleteSource = {},
      onDeleteFailedSources = {},
      onCheckAllSources = {},
      onCheckSingleSource = {},
      onImportUrl = {},
      onImportJsonText = {},
      onImportLocalFile = {},
      onImportSubscription = {},
      onShowToast = {},
      onBack = {},
    )
  }
}

/**
 * 预览 12b：v2.1.0 已装书源管理页（含可读 / 需验证 / 失效 / 已停用 6 态筛选与多选批量管理入口）
 */
@Preview(name = "Installed Sources v2.1", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun SourceManagerInstalledPreview() {
  val sampleSources = listOf(
    LegadoBookSource("https://www.qidian.com", "起点中文", "正版", 0, loginUrl = "https://www.qidian.com/all/", bookSourceComment = "访问任意起点网页写入 Cookie 后点右上角完成即可正常搜索", enabled = true),
    LegadoBookSource("https://www.sto66.com", "思兔阅读", "小说,热门", 0, enabled = true),
    LegadoBookSource("https://api.mangadex.org", "MangaDex 漫画库", "漫画,内置直连", 2, builtinAdapter = "mangadex", enabled = true),
    LegadoBookSource("https://old.dead.test", "旧版失效源", "小说", 0, enabled = false),
  )
  val results = mapOf(
    "https://www.qidian.com" to SourceCheckResult("https://www.qidian.com", SourceHealthState.NEEDS_AUTH, latencyMs = 620, message = "需网页写入 Cookie", authUrl = "https://www.qidian.com/all/"),
    "https://www.sto66.com" to SourceCheckResult("https://www.sto66.com", SourceHealthState.OK, latencyMs = 310, message = "搜16 / 目录80章", verifiedToc = true),
    "https://api.mangadex.org" to SourceCheckResult("https://api.mangadex.org", SourceHealthState.FAILED, latencyMs = 4200, message = "连接超时"),
  )
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.PAPER_MONO) {
    SourceManagerScreen(
      sources = sampleSources,
      subscriptions = emptyList(),
      checkResults = results,
      isCheckingAll = false,
      checkProgress = 0 to 0,
      importingSubId = null,
      isImportingUrl = false,
      initialTab = 0,
      onCreateSource = {},
      onEditSource = {},
      onVerifySource = {},
      onToggleSource = {},
      onBatchSetEnabled = { _, _ -> },
      onDisableBadSources = {},
      onDeleteSource = {},
      onDeleteSourcesBatch = {},
      onDeleteFailedSources = {},
      onCheckAllSources = {},
      onCheckSingleSource = {},
      onImportUrl = {},
      onImportJsonText = {},
      onImportLocalFile = {},
      onImportSubscription = {},
      onShowToast = {},
      onBack = {},
    )
  }
}

/**
 * 预览 11：v2.0.0 放映室主界面（旧书宣纸浅色 + 5 项液态玻璃滑动胶囊底栏 + 35mm 胶片头图）
 */
@Preview(name = "Video Cinema Warm Linen", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun VideoCinemaLightPreview() {
  val sampleState = VideoUiState(
    sources = listOf(
      VideoSource(id = "tvbox:wogg", name = "玩偶哥哥 · 4K弹幕", kind = VideoSourceKind.TVBOX_SPIDER, lang = "zh", enabled = true),
      VideoSource(id = "tvbox:libvio", name = "立播 · 秒播", kind = VideoSourceKind.TVBOX_SPIDER, lang = "zh", enabled = true),
      VideoSource(id = "tvbox:live", name = "央卫直播", kind = VideoSourceKind.M3U_PLAYLIST, lang = "zh", enabled = true),
    ) + VideoShowcaseCatalog.builtinSources,
    selectedSourceId = "tvbox:wogg",
    feedCategories = listOf(
      VideoCategory("1", "电影"),
      VideoCategory("2", "剧集"),
      VideoCategory("3", "动漫"),
      VideoCategory("4", "臻彩4K"),
      VideoCategory("5", "纪录片"),
    ),
    feedItems = VideoShowcaseCatalog.openMovies + VideoShowcaseCatalog.openMovies.map { it.copy(id = it.id + "_2", year = "2026", qualityHint = "4K 60HZ") },
    watchlist = VideoShowcaseCatalog.openMovies.take(2),
    history = listOf(
      VideoShowcaseCatalog.openMovies[1].copy(
        lastWatchedAt = 1L,
        lastEpisodeIndex = 0,
        lastEpisodeTitle = "正片 · 14:48",
        lastPositionMs = 412_000L,
        lastDurationMs = 888_000L,
      ),
    ),
  )
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.WARM_LINEN) {
    ArchiveGridBackground(showGrid = true) {
      Box(modifier = Modifier.fillMaxSize().padding(top = 24.dp)) {
        VideoScreen(
          state = sampleState,
          showNsfw = false,
          onSelectSource = {},
          onSelectFeedMode = {},
          onRefresh = {},
          onLoadMore = {},
          onOpenVideo = {},
          onQuickPlayHero = {},
          onToggleWatchlist = {},
          onOpenSearch = {},
          onOpenSourceManager = {},
          onImportLocalVideo = {},
          onRemoveLocalVideo = {},
        )
        LiquidGlassNavBar(
          selectedTab = ArchiveTab.VIDEO,
          onSelectTab = {},
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 16.dp),
        )
      }
    }
  }
}

/**
 * 预览 12：v2.0.0 放映室主界面（子夜靛蓝深色）
 */
@Preview(name = "Video Cinema Midnight", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun VideoCinemaDarkPreview() {
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.MIDNIGHT_PRUSSIAN) {
    ArchiveGridBackground(showGrid = true) {
      Box(modifier = Modifier.fillMaxSize().padding(top = 24.dp)) {
        VideoScreen(
          state = VideoUiState(feedItems = VideoShowcaseCatalog.openMovies),
          showNsfw = false,
          onSelectSource = {},
          onSelectFeedMode = {},
          onRefresh = {},
          onLoadMore = {},
          onOpenVideo = {},
          onQuickPlayHero = {},
          onToggleWatchlist = {},
          onOpenSearch = {},
          onOpenSourceManager = {},
          onImportLocalVideo = {},
          onRemoveLocalVideo = {},
        )
        LiquidGlassNavBar(
          selectedTab = ArchiveTab.VIDEO,
          onSelectTab = {},
          previewStretchBias = 0.35f,
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 16.dp),
        )
      }
    }
  }
}

/**
 * 预览 13：v2.0.0 影视扩展与 Mangayomi 仓库管理页
 */
@Preview(name = "Video Source Manager", widthDp = 392, heightDp = 852, showBackground = true)
@Composable
fun VideoSourceManagerPreview() {
  val sampleState = VideoUiState(
    repos = listOf(
      VideoRepoRecord(
        url = "https://raw.githubusercontent.com/Mallyd11/mangayomi-anime-extensions/main/anime_index.json",
        name = "Mallyd11/mangayomi-anime-extensions",
        totalCount = 21,
        supportedJsCount = 21,
      ),
    ),
    sources = VideoShowcaseCatalog.builtinSources + listOf(
      VideoSource(id = "my:1356478902", name = "AniKoto", kind = VideoSourceKind.MANGAYOMI_JS, lang = "en", version = "0.4.30", sourceCodeUrl = "https://raw.githubusercontent.com/.../anikoto.js", hasCachedCode = true, enabled = true),
      VideoSource(id = "my:631942785", name = "ReAnime", kind = VideoSourceKind.MANGAYOMI_JS, lang = "en", version = "0.5.5", sourceCodeUrl = "https://raw.githubusercontent.com/.../reanime.js", hasCachedCode = false, enabled = true),
      VideoSource(id = "my:999", name = "Hanime", kind = VideoSourceKind.MANGAYOMI_JS, lang = "en", version = "0.2.0", isNsfw = true, enabled = false),
    ),
  )
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.PAPER_MONO) {
    VideoSourceManagerScreen(
      state = sampleState,
      showNsfw = false,
      showGrid = true,
      onImportUrl = {},
      onImportRawText = {},
      onImportLocalFile = {},
      onSyncRepo = {},
      onRemoveRepo = { _, _ -> },
      onToggleSource = {},
      onSelectSourceAndBrowse = {},
      onRefreshSourceCode = {},
      onPrefetchAll = {},
      onDeleteSource = {},
      onToggleShowNsfw = {},
      onOpenPrefs = {},
      onClosePrefs = {},
      onSavePref = { _, _, _ -> },
      onBack = {},
    )
  }
}

/**
 * 预览 14：v2.0.0 暗房影院全屏放映播放器控制层（横屏 844×390）
 */
@Preview(name = "Video Player Overlay", widthDp = 844, heightDp = 390, showBackground = true)
@Composable
fun VideoPlayerOverlayPreview() {
  SujuanArchiveTheme(themePreset = ArchiveThemePreset.CHARCOAL_INK) {
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0B0B0A))) {
      VideoPosterImage(
        item = VideoShowcaseCatalog.openMovies.first(),
        preferHero = true,
        modifier = Modifier.fillMaxSize(),
      )
      VideoPlayerControlsOverlay(
        title = "春 · Spring",
        episodeLabel = "正片 · 07:44",
        qualityLabel = "1080P · Blender 官方",
        aspectMode = VideoAspectMode.FIT,
        playbackSpeed = 1.25f,
        isPlaying = true,
        isLandscape = true,
        hasPrev = false,
        hasNext = true,
        episodeCount = 12,
        streamCount = 3,
        subtitleCount = 2,
        positionMs = 184_000L,
        bufferedMs = 310_000L,
        durationMs = 464_000L,
        skipIntroSec = 90,
        clockText = "21:40",
        batteryPercent = 82,
        onBack = {},
        onCycleAspect = {},
        onOpenStreams = {},
        onOpenSubtitles = {},
        onOpenSpeed = {},
        onOpenEpisodes = {},
        onLock = {},
        onTogglePlay = {},
        onPrevEpisode = {},
        onNextEpisode = {},
        onScrubChange = {},
        onScrubFinish = {},
        onToggleLandscape = {},
      )
    }
  }
}
