package com.sujuan.archive.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import com.sujuan.archive.data.model.SourceCheckResult
import com.sujuan.archive.data.model.SourceHealthState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import com.sujuan.archive.ui.state.DiscoverChannelState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.CatalogViewMode
import com.sujuan.archive.data.model.ExploreCategory
import com.sujuan.archive.data.model.LegadoBookSource
import com.sujuan.archive.data.model.MediaFilter
import com.sujuan.archive.data.model.MediaType
import com.sujuan.archive.data.seed.ShowcaseCatalog
import com.sujuan.archive.ui.components.ArchiveBookGrid
import com.sujuan.archive.ui.components.ArchiveBookListRow
import com.sujuan.archive.ui.components.ArchiveSectionHeader
import com.sujuan.archive.ui.components.DiscoverBrandHeader
import com.sujuan.archive.ui.components.IsometricBookshelf3D
import com.sujuan.archive.ui.components.MediaFilterStrip
import com.sujuan.archive.ui.components.SelectedBookMetaBar
import com.sujuan.archive.ui.state.DISCOVER_BUILTIN_SOURCE_ID
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

/**
 * 发现页双视图模式：
 * - [SHELF_3D]：精选立体展架（修长长方体 3D 书架 + 快捷分类条 + 底部目录索引）
 * - [SOURCE_SQUARE]：书源广场（仿 Legado 展开式手风琴书源发现，支持 `layout_flexBasisPercent` 分组与独立榜单页）
 */
enum class DiscoverViewTab(val label: String) {
  SHELF_3D("立体展架"),
  SOURCE_SQUARE("书源广场"),
}

/**
 * Tab 1 · 发现页（v3 · 图书馆）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
  activeChannel: MediaType,
  novelState: DiscoverChannelState,
  comicState: DiscoverChannelState,
  exploreSources: List<LegadoBookSource>,
  viewMode: CatalogViewMode,
  enabledSourceCount: Int,
  onSelectChannel: (MediaType) -> Unit,
  onSelectDiscoverSource: (String) -> Unit,
  onSelectCategory: (String) -> Unit,
  onRefresh: () -> Unit,
  onLoadMore: () -> Unit,
  onSelectIndex: (Int) -> Unit,
  onToggleViewMode: () -> Unit,
  onOpenBook: (BookItem) -> Unit,
  onOpenSearch: () -> Unit,
  onOpenSources: () -> Unit,
  onDeleteSource: (String) -> Unit = {},
  onResolveSourceCategories: (LegadoBookSource) -> List<ExploreCategory> = { emptyList() },
  onOpenExploreCategoryPage: (LegadoBookSource, ExploreCategory) -> Unit = { _, _ -> },
  onOpenSourceVerify: (url: String, sourceUrl: String?, sourceName: String, reason: String?) -> Unit = { _, _, _, _ -> },
  sourceCheckResults: Map<String, SourceCheckResult> = emptyMap(),
  initialDiscoverTab: DiscoverViewTab = DiscoverViewTab.SHELF_3D,
  externalDiscoverTab: DiscoverViewTab? = null,
  onDiscoverTabChanged: ((DiscoverViewTab) -> Unit)? = null,
  initialExpandedSourceUrl: String? = null,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  var internalTab by remember(initialDiscoverTab) { mutableStateOf(initialDiscoverTab) }
  val activeTab = externalDiscoverTab ?: internalTab
  val setActiveTab: (DiscoverViewTab) -> Unit = { next ->
    internalTab = next
    onDiscoverTabChanged?.invoke(next)
  }
  var showSourcePicker by remember { mutableStateOf(false) }

  // 严格按小说 / 漫画频道隔离数据源与展示态，切换频道互不干涉、永不互相清空
  val channelState = if (activeChannel == MediaType.COMIC) comicState else novelState
  val channelExploreSources = remember(exploreSources, activeChannel) {
    exploreSources.filter { it.mediaType == activeChannel }
  }
  val novelSourceCount = remember(exploreSources) { exploreSources.count { it.mediaType == MediaType.NOVEL } }
  val comicSourceCount = remember(exploreSources) { exploreSources.count { it.mediaType == MediaType.COMIC } }

  AnimatedContent(
    targetState = activeTab,
    transitionSpec = {
      val forward = targetState.ordinal > initialState.ordinal
      val ease = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
      (slideInHorizontally(tween(240, easing = ease)) { if (forward) it / 5 else -it / 5 } + fadeIn(tween(200)))
        .togetherWith(slideOutHorizontally(tween(180)) { if (forward) -it / 6 else it / 6 } + fadeOut(tween(140)))
    },
    label = "discover_submode",
    modifier = modifier.fillMaxSize(),
  ) { currentDiscoverTab ->
    if (currentDiscoverTab == DiscoverViewTab.SOURCE_SQUARE) {
      DiscoverSourceSquareBody(
        activeChannel = activeChannel,
        novelSourceCount = novelSourceCount,
        comicSourceCount = comicSourceCount,
        exploreSources = channelExploreSources,
        enabledSourceCount = enabledSourceCount,
        activeTab = currentDiscoverTab,
        onSelectChannel = onSelectChannel,
        onSelectTab = setActiveTab,
        onOpenSearch = onOpenSearch,
        onOpenSources = onOpenSources,
        onDeleteSource = onDeleteSource,
        onResolveSourceCategories = onResolveSourceCategories,
        onOpenExploreCategoryPage = onOpenExploreCategoryPage,
        onOpenSourceVerify = onOpenSourceVerify,
        sourceCheckResults = sourceCheckResults,
        initialExpandedSourceUrl = initialExpandedSourceUrl,
      )
    } else {
      DiscoverShelf3DBody(
        activeChannel = activeChannel,
        novelSourceCount = novelSourceCount,
        comicSourceCount = comicSourceCount,
        books = channelState.books,
        currentSourceId = channelState.sourceId,
        currentSourceName = channelState.sourceName,
        exploreCategories = channelState.exploreCategories,
        exploreSources = channelExploreSources,
        category = channelState.category,
        selectedIndex = channelState.selectedIndex,
        viewMode = viewMode,
        isLoading = channelState.isLoading,
        error = channelState.error,
        verificationUrl = channelState.verificationUrl,
        currentPage = channelState.page,
        enabledSourceCount = enabledSourceCount,
        activeTab = currentDiscoverTab,
        onSelectChannel = onSelectChannel,
        onSelectTab = setActiveTab,
        onOpenSourcePicker = { showSourcePicker = true },
        onSelectCategory = onSelectCategory,
        onRefresh = onRefresh,
        onLoadMore = onLoadMore,
        onSelectIndex = onSelectIndex,
        onToggleViewMode = onToggleViewMode,
        onOpenBook = onOpenBook,
        onOpenSearch = onOpenSearch,
        onOpenSources = onOpenSources,
        onOpenSourceVerify = onOpenSourceVerify,
      )
    }
  }

  // 发现页动态书源选择抽屉（严格仅展示当前「小说」或「漫画」频道的可用源，互不串扰）
  if (showSourcePicker) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var pickQuery by remember { mutableStateOf("") }
    val shownSources = remember(channelExploreSources, pickQuery) {
      val q = pickQuery.trim()
      channelExploreSources.filter { src ->
        q.isEmpty() || src.bookSourceName.contains(q, true) || src.displayGroup.contains(q, true)
      }
    }

    ModalBottomSheet(
      onDismissRequest = { showSourcePicker = false },
      sheetState = sheetState,
      containerColor = colors.background,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 300.dp, max = 560.dp)
          .padding(horizontal = ArchiveSpacing.pageHorizontal),
      ) {
        Text("选择${activeChannel.label}书源", style = ArchiveType.sectionTitle, color = colors.inkPrimary)
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = "仅更新当前${activeChannel.label}展架，不影响另一个频道（共 ${channelExploreSources.size} 个${activeChannel.label}源）",
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface)
            .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(ArchiveIcons.Search, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(14.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Box(modifier = Modifier.weight(1f)) {
            if (pickQuery.isEmpty()) Text("筛选${activeChannel.label}书源", style = ArchiveType.caption, color = colors.inkMuted)
            BasicTextField(
              value = pickQuery,
              onValueChange = { pickQuery = it },
              singleLine = true,
              textStyle = ArchiveType.caption.copy(color = colors.inkPrimary),
              cursorBrush = SolidColor(colors.inkPrimary),
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }
        Spacer(modifier = Modifier.height(10.dp))
        LazyColumn(
          modifier = Modifier.weight(1f).fillMaxWidth(),
          contentPadding = PaddingValues(bottom = 28.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          if (shownSources.isEmpty()) {
            item(key = "no_discover_src") {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                Text("暂无支持文库展架的已装${activeChannel.label}书源", style = ArchiveType.body, color = colors.inkMuted)
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                  modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.primaryButtonBg)
                    .clickable {
                      showSourcePicker = false
                      onOpenSources()
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                  Text("去导入书源", style = ArchiveType.caption, color = colors.primaryButtonFg)
                }
              }
            }
          }
          itemsIndexed(shownSources, key = { i, s -> "$i:${s.bookSourceUrl}" }) { _, src ->
            DiscoverSourceOptionRow(
              title = src.bookSourceName,
              meta = "${src.mediaType.label} · ${src.displayGroup}",
              selected = channelState.sourceId == src.bookSourceUrl,
              onClick = {
                showSourcePicker = false
                onSelectDiscoverSource(src.bookSourceUrl)
              },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun DiscoverShelf3DBody(
  activeChannel: MediaType,
  novelSourceCount: Int,
  comicSourceCount: Int,
  books: List<BookItem>,
  currentSourceId: String,
  currentSourceName: String,
  exploreCategories: List<ExploreCategory>,
  exploreSources: List<LegadoBookSource>,
  category: String,
  selectedIndex: Int,
  viewMode: CatalogViewMode,
  isLoading: Boolean,
  error: String?,
  verificationUrl: String?,
  currentPage: Int,
  enabledSourceCount: Int,
  activeTab: DiscoverViewTab,
  onSelectChannel: (MediaType) -> Unit,
  onSelectTab: (DiscoverViewTab) -> Unit,
  onOpenSourcePicker: () -> Unit,
  onSelectCategory: (String) -> Unit,
  onRefresh: () -> Unit,
  onLoadMore: () -> Unit,
  onSelectIndex: (Int) -> Unit,
  onToggleViewMode: () -> Unit,
  onOpenBook: (BookItem) -> Unit,
  onOpenSearch: () -> Unit,
  onOpenSources: () -> Unit,
  onOpenSourceVerify: (url: String, sourceUrl: String?, sourceName: String, reason: String?) -> Unit,
) {
  val colors = ArchiveTheme.colors
  var categoryDropdownOpen by remember { mutableStateOf(false) }

  val isBuiltin = currentSourceId == DISCOVER_BUILTIN_SOURCE_ID
  val clickableExploreCategories = remember(exploreCategories) {
    exploreCategories.filter { !it.isHeader && it.url.isNotBlank() }
  }
  val categoryLabels = remember(isBuiltin, clickableExploreCategories) {
    if (isBuiltin) ShowcaseCatalog.discoverCategories
    else clickableExploreCategories.map { it.title }.ifEmpty { listOf("默认榜单") }
  }

  // 小说与漫画已按独立频道分治，展架内直接展示当前频道的全部书目，不再出现切换类型后被过滤成 0 本的情况
  val filteredBooks = books

  val safeIndex = selectedIndex.coerceIn(0, (filteredBooks.size - 1).coerceAtLeast(0))
  val activeBook = filteredBooks.getOrNull(safeIndex)

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
  ) {
    DiscoverBrandHeader(
      onSearchClick = onOpenSearch,
      onSourceClick = onOpenSources,
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.xs))

    // 文库顶栏：左侧「小说 ｜ 漫画」独立分治胶囊 + 右侧「展架 / 广场」与刷新键
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = ArchiveSpacing.pageHorizontal),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      DiscoverChannelSwitchBar(
        activeChannel = activeChannel,
        novelCount = novelSourceCount,
        comicCount = comicSourceCount,
        onSelectChannel = onSelectChannel,
      )
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(colors.surfaceSubtle.copy(alpha = 0.9f))
            .border(0.7.dp, colors.hairline, RoundedCornerShape(999.dp))
            .padding(2.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          DiscoverViewTab.entries.forEach { tab ->
            val sel = tab == activeTab
            val text = if (tab == DiscoverViewTab.SOURCE_SQUARE) "广场" else "展架"
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (sel) colors.surfaceRaised else colors.surfaceSubtle.copy(alpha = 0f))
                .clickable(role = Role.Tab) { onSelectTab(tab) }
                .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
              Text(
                text = text,
                style = ArchiveType.indexMeta,
                color = if (sel) colors.inkPrimary else colors.inkMuted,
              )
            }
          }
        }
        Box(
          modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(colors.surfaceRaised.copy(alpha = 0.85f))
            .border(0.7.dp, colors.hairline, CircleShape)
            .clickable(enabled = !isLoading, role = Role.Button, onClick = onRefresh),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = ArchiveIcons.Refresh,
            contentDescription = "刷新榜单",
            tint = colors.inkPrimary,
            modifier = Modifier.size(14.dp),
          )
        }
      }
    }

    Spacer(modifier = Modifier.height(10.dp))

    // 单行胶囊工具栏：[ 📁 当前频道书源 · 分类 ▾ ]   20 本   (广场速达)  (布局圆键)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = ArchiveSpacing.pageHorizontal),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier
          .weight(1f)
          .height(40.dp)
          .clip(RoundedCornerShape(999.dp))
          .background(colors.surfaceRaised.copy(alpha = 0.88f))
          .border(0.75.dp, colors.hairline, RoundedCornerShape(999.dp))
          .clickable(role = Role.Button, onClick = onOpenSourcePicker)
          .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = ArchiveIcons.LocalFolder,
          contentDescription = null,
          tint = colors.inkPrimary,
          modifier = Modifier.size(15.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = if (category.isNotBlank()) "$currentSourceName · $category" else currentSourceName,
          style = ArchiveType.caption,
          color = colors.inkPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Icon(
          imageVector = ArchiveIcons.ChevronDown,
          contentDescription = "切换书源",
          tint = colors.inkMuted,
          modifier = Modifier.size(15.dp),
        )
      }

      Spacer(modifier = Modifier.width(10.dp))
      Text(
        text = "${filteredBooks.size} 本",
        style = ArchiveType.indexMeta,
        color = colors.inkMuted,
      )
      Spacer(modifier = Modifier.width(8.dp))

      Box(
        modifier = Modifier
          .size(38.dp)
          .clip(CircleShape)
          .background(colors.surfaceRaised.copy(alpha = 0.85f))
          .border(0.75.dp, colors.hairline, CircleShape)
          .clickable(role = Role.Button, onClick = onToggleViewMode),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = if (viewMode == CatalogViewMode.GRID) ArchiveIcons.LayoutGrid else ArchiveIcons.LayoutList,
          contentDescription = "切换网格或列表视图",
          tint = colors.inkPrimary,
          modifier = Modifier.size(16.dp),
        )
      }
    }

    // 轻量分类速切条（仅 1 行可横滑，不破坏首屏留白）
    if (categoryLabels.size > 1) {
      Spacer(modifier = Modifier.height(10.dp))
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .padding(horizontal = ArchiveSpacing.pageHorizontal),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        categoryLabels.take(24).forEach { label ->
          val active = label == category
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(999.dp))
              .background(if (active) colors.primaryButtonBg else colors.surface.copy(alpha = 0.72f))
              .border(
                width = if (active) 0.dp else 0.7.dp,
                color = if (active) colors.primaryButtonBg else colors.hairline,
                shape = RoundedCornerShape(999.dp),
              )
              .clickable(role = Role.Tab) { onSelectCategory(label) }
              .padding(horizontal = 11.dp, vertical = 5.dp),
          ) {
            Text(
              text = label,
              style = ArchiveType.indexMeta,
              color = if (active) colors.primaryButtonFg else colors.inkSecondary,
              maxLines = 1,
            )
          }
        }
        if (categoryLabels.size > 24) {
          Box {
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(colors.surfaceSubtle)
                .border(0.7.dp, colors.hairline, RoundedCornerShape(999.dp))
                .clickable { categoryDropdownOpen = true }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
              Text("全部 (${categoryLabels.size}) ∨", style = ArchiveType.indexMeta, color = colors.inkPrimary)
            }
            DropdownMenu(
              expanded = categoryDropdownOpen,
              onDismissRequest = { categoryDropdownOpen = false },
              modifier = Modifier
                .heightIn(max = 320.dp)
                .background(colors.surface),
            ) {
              categoryLabels.forEach { label ->
                DropdownMenuItem(
                  text = { Text(label, style = ArchiveType.caption, color = colors.inkPrimary) },
                  onClick = {
                    categoryDropdownOpen = false
                    onSelectCategory(label)
                  },
                )
              }
            }
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(6.dp))

    // 首屏视觉焦点：对标参考视频 2 的 3D 等轴测立体书架 + 微光加载骨架屏
    when {
      exploreSources.isEmpty() && filteredBooks.isEmpty() && !isLoading -> {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(332.dp)
            .padding(horizontal = ArchiveSpacing.pageHorizontal),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
              .clip(RoundedCornerShape(ArchiveRadius.card))
              .background(colors.surface.copy(alpha = 0.92f))
              .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
              .padding(24.dp),
          ) {
            Text("尚未导入${activeChannel.label}书源", style = ArchiveType.cardTitle, color = colors.inkPrimary)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = "小说与漫画文库已完全独立分治；可在书源管理导入或启用${activeChannel.label}书源。",
              style = ArchiveType.caption,
              color = colors.inkMuted,
            )
            Spacer(modifier = Modifier.height(14.dp))
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(colors.primaryButtonBg)
                .clickable(onClick = onOpenSources)
                .padding(horizontal = 18.dp, vertical = 9.dp),
            ) {
              Text("去管理书源", style = ArchiveType.caption, color = colors.primaryButtonFg)
            }
          }
        }
      }
      isLoading && filteredBooks.isEmpty() -> {
        DiscoverShelfShimmerPlaceholder(
          sourceName = currentSourceName,
          modifier = Modifier.padding(horizontal = ArchiveSpacing.pageHorizontal),
        )
      }
      error != null && filteredBooks.isEmpty() -> {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(332.dp)
            .padding(horizontal = ArchiveSpacing.pageHorizontal),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
              .clip(RoundedCornerShape(ArchiveRadius.card))
              .background(colors.surface.copy(alpha = 0.92f))
              .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
              .padding(24.dp),
          ) {
            Text(
              text = error,
              style = ArchiveType.caption,
              color = if (verificationUrl != null) colors.inkPrimary else colors.inkSecondary,
              textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              if (!isBuiltin && (verificationUrl != null || currentSourceId.startsWith("http"))) {
                Box(
                  modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.primaryButtonBg)
                    .clickable {
                      onOpenSourceVerify(
                        verificationUrl ?: currentSourceId,
                        currentSourceId.takeIf { it.startsWith("http") },
                        currentSourceName,
                        error,
                      )
                    }
                    .padding(horizontal = 13.dp, vertical = 7.dp),
                ) {
                  Text(
                    text = if (verificationUrl != null) "登录 / 验证" else "网页打开",
                    style = ArchiveType.caption,
                    color = colors.primaryButtonFg,
                  )
                }
              }
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .background(if (verificationUrl == null) colors.primaryButtonBg else colors.surfaceSubtle)
                  .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
                  .clickable(onClick = onRefresh)
                  .padding(horizontal = 14.dp, vertical = 7.dp),
              ) {
                Text(
                  text = "重试",
                  style = ArchiveType.caption,
                  color = if (verificationUrl == null) colors.primaryButtonFg else colors.inkPrimary,
                )
              }
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .background(colors.surfaceSubtle)
                  .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
                  .clickable(onClick = onOpenSourcePicker)
                  .padding(horizontal = 13.dp, vertical = 7.dp),
              ) {
                Text("换源", style = ArchiveType.caption, color = colors.inkPrimary)
              }
            }
          }
        }
      }
      else -> {
        if (isLoading) {
          LinearProgressIndicator(
            color = colors.inkPrimary,
            trackColor = colors.hairline,
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal)
              .height(2.dp),
          )
        }
        IsometricBookshelf3D(
          books = filteredBooks,
          selectedIndex = safeIndex,
          onSelectIndex = onSelectIndex,
          onOpenBook = onOpenBook,
          height = 350.dp,
          emptyTitle = "当前分类暂无书籍",
          emptyHint = "可切换上方分类，或点右上「广场」浏览全部书源分类",
        )
      }
    }

    Spacer(modifier = Modifier.height(ArchiveSpacing.xs))

    SelectedBookMetaBar(
      book = activeBook,
      currentIndex = safeIndex,
      totalCount = filteredBooks.size,
      onPrevious = {
        if (filteredBooks.isNotEmpty()) {
          val prev = if (safeIndex == 0) filteredBooks.lastIndex else safeIndex - 1
          onSelectIndex(prev)
        }
      },
      onNext = {
        if (filteredBooks.isNotEmpty()) {
          val next = (safeIndex + 1) % filteredBooks.size
          onSelectIndex(next)
        }
      },
      onOpenBook = onOpenBook,
      showSynopsis = false,
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.lg))

    ArchiveSectionHeader(
      indexLabel = "02 / ARCHIVE INDEX",
      title = if (category.isNotBlank()) "$currentSourceName · $category" else "${activeChannel.label}目录",
      trailing = {
        Text(
          text = "第 $currentPage 页",
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
        )
      },
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.md))

    if (viewMode == CatalogViewMode.GRID) {
      ArchiveBookGrid(
        books = filteredBooks,
        onOpenBook = onOpenBook,
        columns = 3,
      )
    } else {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal),
        verticalArrangement = Arrangement.spacedBy(ArchiveSpacing.sm),
      ) {
        filteredBooks.forEach { book ->
          ArchiveBookListRow(book = book, onClick = { onOpenBook(book) })
        }
      }
    }

    if (!isBuiltin && filteredBooks.isNotEmpty()) {
      Spacer(modifier = Modifier.height(ArchiveSpacing.lg))
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal)
          .height(42.dp)
          .clip(RoundedCornerShape(ArchiveRadius.control))
          .background(colors.surface)
          .border(0.75.dp, colors.borderStrong, RoundedCornerShape(ArchiveRadius.control))
          .clickable(enabled = !isLoading, onClick = onLoadMore),
        contentAlignment = Alignment.Center,
      ) {
        if (isLoading) {
          CircularProgressIndicator(color = colors.inkPrimary, strokeWidth = 1.5.dp, modifier = Modifier.size(16.dp))
        } else {
          Text("加载下一页", style = ArchiveType.caption, color = colors.inkPrimary)
        }
      }
    }

    Spacer(modifier = Modifier.height(ArchiveSpacing.dockClearance))
  }
}

/** 立体书架加载时的建筑级微光骨架占位（消除纯空白等待感） */
@Composable
private fun DiscoverShelfShimmerPlaceholder(
  sourceName: String,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  val transition = rememberInfiniteTransition(label = "shelf_shimmer")
  val shift by transition.animateFloat(
    initialValue = -1f,
    targetValue = 2f,
    animationSpec = infiniteRepeatable(
      animation = tween(1200, easing = LinearEasing),
      repeatMode = RepeatMode.Restart,
    ),
    label = "shimmer_x",
  )
  val shimmerBrush = Brush.linearGradient(
    colors = listOf(
      colors.surfaceSubtle.copy(alpha = 0.65f),
      colors.surfaceRaised.copy(alpha = 0.95f),
      colors.surfaceSubtle.copy(alpha = 0.65f),
    ),
    start = Offset(shift * 260f, 0f),
    end = Offset(shift * 260f + 220f, 240f),
  )

  Column(
    modifier = modifier
      .fillMaxWidth()
      .height(350.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.Bottom,
    ) {
      listOf(180.dp, 195.dp, 240.dp, 195.dp, 180.dp).forEachIndexed { idx, h ->
        val w = if (idx == 2) 106.dp else 32.dp
        Box(
          modifier = Modifier
            .width(w)
            .height(h)
            .clip(RoundedCornerShape(4.dp))
            .background(shimmerBrush)
            .border(0.7.dp, colors.hairline, RoundedCornerShape(4.dp)),
        )
      }
    }
    Spacer(modifier = Modifier.height(18.dp))
    Text(
      text = "正在加载「$sourceName」榜单…",
      style = ArchiveType.indexMeta,
      color = colors.inkMuted,
    )
  }
}

@Composable
private fun DiscoverChannelSwitchBar(
  activeChannel: MediaType,
  novelCount: Int,
  comicCount: Int,
  onSelectChannel: (MediaType) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  Row(
    modifier = modifier
      .clip(RoundedCornerShape(999.dp))
      .background(colors.surfaceSubtle.copy(alpha = 0.92f))
      .border(0.75.dp, colors.hairline, RoundedCornerShape(999.dp))
      .padding(3.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    listOf(
      MediaType.NOVEL to "小说",
      MediaType.COMIC to "漫画",
    ).forEach { (type, label) ->
      val selected = activeChannel == type
      val count = if (type == MediaType.NOVEL) novelCount else comicCount
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(999.dp))
          .background(if (selected) colors.primaryButtonBg else colors.surfaceSubtle.copy(alpha = 0f))
          .clickable(role = Role.Tab) { onSelectChannel(type) }
          .padding(horizontal = 13.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = if (count > 0) "$label $count" else label,
          style = ArchiveType.caption,
          color = if (selected) colors.primaryButtonFg else colors.inkSecondary,
          maxLines = 1,
        )
      }
    }
  }
}

/**
 * 书源广场：小说与漫画独立分治 + 手风琴分类胶囊网格 + 条目左滑删除。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverSourceSquareBody(
  activeChannel: MediaType,
  novelSourceCount: Int,
  comicSourceCount: Int,
  exploreSources: List<LegadoBookSource>,
  enabledSourceCount: Int,
  activeTab: DiscoverViewTab,
  onSelectChannel: (MediaType) -> Unit,
  onSelectTab: (DiscoverViewTab) -> Unit,
  onOpenSearch: () -> Unit,
  onOpenSources: () -> Unit,
  onDeleteSource: (String) -> Unit,
  onResolveSourceCategories: (LegadoBookSource) -> List<ExploreCategory>,
  onOpenExploreCategoryPage: (LegadoBookSource, ExploreCategory) -> Unit,
  onOpenSourceVerify: (url: String, sourceUrl: String?, sourceName: String, reason: String?) -> Unit,
  sourceCheckResults: Map<String, SourceCheckResult> = emptyMap(),
  initialExpandedSourceUrl: String?,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  var filterText by remember { mutableStateOf("") }
  var selectedGroup by remember(activeChannel) { mutableStateOf("全部分组") }
  var groupMenuExpanded by remember { mutableStateOf(false) }
  var expandedUrls by remember(initialExpandedSourceUrl) {
    mutableStateOf(
      if (!initialExpandedSourceUrl.isNullOrBlank()) setOf(initialExpandedSourceUrl)
      else emptySet(),
    )
  }

  val allGroups = remember(exploreSources) {
    listOf("全部分组") + exploreSources
      .flatMap { it.groupsList.ifEmpty { listOf(it.displayGroup) } }
      .distinct()
      .sorted()
      .take(40)
  }

  val filteredSources = remember(exploreSources, filterText, selectedGroup) {
    val q = filterText.trim()
    exploreSources.filter { src ->
      val gOk = selectedGroup == "全部分组" ||
        src.groupsList.any { it.equals(selectedGroup, true) } ||
        src.displayGroup == selectedGroup
      val qOk = q.isEmpty() ||
        src.bookSourceName.contains(q, true) ||
        src.displayGroup.contains(q, true) ||
        src.bookSourceUrl.contains(q, true)
      gOk && qOk
    }
  }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(bottom = ArchiveSpacing.dockClearance),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item(key = "header") {
      Column {
        DiscoverBrandHeader(
          onSearchClick = onOpenSearch,
          onSourceClick = onOpenSources,
        )
        DiscoverModeSwitchBar(
          activeTab = activeTab,
          exploreSourceCount = exploreSources.size,
          onSelectTab = onSelectTab,
          modifier = Modifier.padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp),
        )
        Spacer(modifier = Modifier.height(10.dp))

        // 「筛选发现」搜索条 + 右侧分组筛选图标（对照参考视频顶栏）
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier
              .weight(1f)
              .height(40.dp)
              .clip(RoundedCornerShape(999.dp))
              .background(colors.surface.copy(alpha = 0.94f))
              .border(0.8.dp, colors.borderStrong, RoundedCornerShape(999.dp))
              .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = ArchiveIcons.Search,
              contentDescription = null,
              tint = colors.inkMuted,
              modifier = Modifier.size(15.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
              if (filterText.isEmpty()) {
                Text("筛选文库书源（名称 / 分组 / 域名）", style = ArchiveType.caption, color = colors.inkMuted)
              }
              BasicTextField(
                value = filterText,
                onValueChange = { filterText = it },
                singleLine = true,
                textStyle = ArchiveType.body.copy(color = colors.inkPrimary),
                cursorBrush = SolidColor(colors.inkPrimary),
                modifier = Modifier.fillMaxWidth(),
              )
            }
            if (filterText.isNotEmpty()) {
              Icon(
                imageVector = ArchiveIcons.Close,
                contentDescription = "清空",
                tint = colors.inkMuted,
                modifier = Modifier
                  .size(15.dp)
                  .clickable { filterText = "" },
              )
            }
          }

          Box {
            Box(
              modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (selectedGroup == "全部分组") colors.surface else colors.primaryButtonBg)
                .border(0.8.dp, colors.borderStrong, RoundedCornerShape(10.dp))
                .clickable(role = Role.Button) { groupMenuExpanded = true },
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = ArchiveIcons.Sliders,
                contentDescription = "按分组筛选",
                tint = if (selectedGroup == "全部分组") colors.inkPrimary else colors.primaryButtonFg,
                modifier = Modifier.size(17.dp),
              )
            }
            DropdownMenu(
              expanded = groupMenuExpanded,
              onDismissRequest = { groupMenuExpanded = false },
              modifier = Modifier.background(colors.surface),
            ) {
              allGroups.forEach { grp ->
                DropdownMenuItem(
                  text = {
                    Text(
                      text = if (grp == selectedGroup) "· $grp" else grp,
                      style = ArchiveType.caption,
                      color = if (grp == selectedGroup) colors.inkPrimary else colors.inkSecondary,
                    )
                  },
                  onClick = {
                    selectedGroup = grp
                    groupMenuExpanded = false
                  },
                )
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 小说 / 漫画独立频道切换 + 左滑删除提示 + 计数 + 一键收起
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          DiscoverChannelSwitchBar(
            activeChannel = activeChannel,
            novelCount = novelSourceCount,
            comicCount = comicSourceCount,
            onSelectChannel = onSelectChannel,
          )
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (expandedUrls.isNotEmpty()) {
              Text(
                text = "收起",
                style = ArchiveType.indexMeta,
                color = colors.inkPrimary,
                modifier = Modifier
                  .clip(RoundedCornerShape(4.dp))
                  .background(colors.surfaceRaised)
                  .clickable { expandedUrls = emptySet() }
                  .padding(horizontal = 7.dp, vertical = 3.dp),
              )
            }
            Text(
              text = "${filteredSources.size} 源 · 左滑可删",
              style = ArchiveType.indexMeta,
              color = colors.inkMuted,
            )
          }
        }
        Spacer(modifier = Modifier.height(4.dp))
      }
    }

    if (filteredSources.isEmpty()) {
      item(key = "empty_square") {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 48.dp)
            .clip(RoundedCornerShape(ArchiveRadius.card))
            .background(colors.surface.copy(alpha = 0.86f))
            .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
            .padding(28.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text("没有匹配的文库书源", style = ArchiveType.cardTitle, color = colors.inkPrimary)
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = "可清空筛选关键词，或前往「书源管理」导入更多支持文库分类规则的书源。",
            style = ArchiveType.caption,
            color = colors.inkMuted,
            textAlign = TextAlign.Center,
          )
        }
      }
    } else {
      itemsIndexed(
        items = filteredSources,
        key = { _, src -> src.bookSourceUrl },
      ) { _, src ->
        val isExpanded = src.bookSourceUrl in expandedUrls
        val checkResult = sourceCheckResults[src.bookSourceUrl]
        val dismissState = rememberSwipeToDismissBoxState(
          confirmValueChange = { target ->
            if (target == SwipeToDismissBoxValue.EndToStart) {
              expandedUrls = expandedUrls - src.bookSourceUrl
              onDeleteSource(src.bookSourceUrl)
              true
            } else {
              false
            }
          },
          positionalThreshold = { totalDistance -> totalDistance * 0.42f },
        )

        SwipeToDismissBox(
          state = dismissState,
          enableDismissFromStartToEnd = false,
          enableDismissFromEndToStart = true,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal),
          backgroundContent = {
            Box(
              modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.statusError)
                .padding(horizontal = 18.dp),
              contentAlignment = Alignment.CenterEnd,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Icon(
                  imageVector = ArchiveIcons.Trash,
                  contentDescription = "左滑删除书源",
                  tint = colors.primaryButtonFg,
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  text = "左滑删除",
                  style = ArchiveType.caption,
                  color = colors.primaryButtonFg,
                )
              }
            }
          },
        ) {
          ExploreSourceAccordionItem(
            source = src,
            checkResult = checkResult,
            isExpanded = isExpanded,
            onToggle = {
              expandedUrls = if (isExpanded) {
                expandedUrls - src.bookSourceUrl
              } else {
                expandedUrls + src.bookSourceUrl
              }
            },
            resolveCategories = { onResolveSourceCategories(src) },
            onClickCategory = { cat -> onOpenExploreCategoryPage(src, cat) },
            onClickVerify = {
              val target = checkResult?.authUrl?.takeIf { it.startsWith("http") }
                ?: src.loginUrl?.takeIf { it.startsWith("http") }
                ?: src.bookSourceUrl
              val hint = src.bookSourceComment?.takeIf { it.isNotBlank() }?.lineSequence()?.firstOrNull()?.take(80)
                ?: "打开内置网页手动登录或同步会话 Cookie"
              onOpenSourceVerify(target, src.bookSourceUrl, src.bookSourceName, hint)
            },
          )
        }
      }
    }
  }
}

@Composable
private fun DiscoverModeSwitchBar(
  activeTab: DiscoverViewTab,
  exploreSourceCount: Int,
  onSelectTab: (DiscoverViewTab) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(ArchiveRadius.control))
      .background(colors.surfaceSubtle.copy(alpha = 0.9f))
      .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.control))
      .padding(3.dp),
    horizontalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    DiscoverViewTab.entries.forEach { tab ->
      val selected = tab == activeTab
      val text = if (tab == DiscoverViewTab.SOURCE_SQUARE && exploreSourceCount > 0) {
        "${tab.label} · $exploreSourceCount"
      } else tab.label
      Box(
        modifier = Modifier
          .weight(1f)
          .clip(RoundedCornerShape(7.dp))
          .background(if (selected) colors.surface else colors.surfaceSubtle.copy(alpha = 0f))
          .then(
            if (selected) Modifier.border(0.7.dp, colors.borderStrong, RoundedCornerShape(7.dp))
            else Modifier,
          )
          .clickable(role = Role.Tab) { onSelectTab(tab) }
          .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = text,
          style = ArchiveType.caption,
          color = if (selected) colors.inkPrimary else colors.inkMuted,
          maxLines = 1,
        )
      }
    }
  }
}

@Composable
private fun ExploreSourceAccordionItem(
  source: LegadoBookSource,
  checkResult: SourceCheckResult? = null,
  isExpanded: Boolean,
  onToggle: () -> Unit,
  resolveCategories: () -> List<ExploreCategory>,
  onClickCategory: (ExploreCategory) -> Unit,
  onClickVerify: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  val chevronRotation by animateFloatAsState(
    targetValue = if (isExpanded) 90f else 0f,
    animationSpec = tween(200),
    label = "accordion_chevron",
  )

  Column(modifier = modifier.fillMaxWidth()) {
    // 书源标题卡片行（对照视频圆角条目 + 右侧 `>` 箭头）
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(if (isExpanded) colors.surfaceRaised.copy(alpha = 0.92f) else colors.surface.copy(alpha = 0.92f))
        .border(
          width = if (isExpanded) 0.9.dp else 0.75.dp,
          color = if (isExpanded) colors.borderStrong else colors.hairline,
          shape = RoundedCornerShape(10.dp),
        )
        .clickable(role = Role.Button, onClick = onToggle)
        .padding(horizontal = 14.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = source.bookSourceName,
          style = ArchiveType.control,
          color = colors.inkPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = buildString {
            append(source.mediaType.label)
            append(" · ")
            append(source.displayGroup)
            if (source.isBuiltinApi) append(" · 内置API")
            if (!source.loginUrl.isNullOrBlank()) append(" · 支持登录")
          },
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (isExpanded && !source.isBuiltinApi && source.bookSourceUrl.startsWith("http")) {
        val needsAuth = checkResult?.state == SourceHealthState.NEEDS_AUTH
        val btnLabel = when {
          needsAuth -> "去验证"
          !source.loginUrl.isNullOrBlank() -> "登录"
          else -> "网页"
        }
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (needsAuth) colors.primaryButtonBg else colors.surface)
            .border(0.65.dp, if (needsAuth) colors.primaryButtonBg else colors.hairline, RoundedCornerShape(6.dp))
            .clickable(role = Role.Button, onClick = onClickVerify)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
          Text(
            text = btnLabel,
            style = ArchiveType.indexMeta,
            color = if (needsAuth) colors.primaryButtonFg else colors.inkSecondary,
          )
        }
        Spacer(modifier = Modifier.width(8.dp))
      }
      Icon(
        imageVector = ArchiveIcons.ChevronRight,
        contentDescription = if (isExpanded) "收起分类" else "展开分类",
        tint = if (isExpanded) colors.inkPrimary else colors.inkMuted,
        modifier = Modifier
          .size(16.dp)
          .rotate(chevronRotation),
      )
    }

    // 展开的分类胶囊网格（懒解析）
    AnimatedVisibility(
      visible = isExpanded,
      enter = expandVertically(tween(220)) + fadeIn(tween(180)),
      exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
    ) {
      val categories = remember(source.bookSourceUrl, source.exploreUrl) { resolveCategories() }
      val packedRows = remember(categories) { packExploreCategoryRows(categories) }

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 8.dp, bottom = 6.dp, start = 4.dp, end = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (packedRows.isEmpty()) {
          Text(
            text = "未能从该书源解析出有效发现分类（可能依赖特定 JS 脚本）",
            style = ArchiveType.caption,
            color = colors.inkMuted,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
          )
        } else {
          packedRows.forEach { rowSpec ->
            if (rowSpec.isSectionHeader) {
              val headerItem = rowSpec.items.first()
              // 整行分组标题胶囊（对照参考视频「全部分类」居中圆角条）
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(999.dp))
                  .background(colors.surfaceSubtle.copy(alpha = 0.95f))
                  .border(0.65.dp, colors.hairline, RoundedCornerShape(999.dp))
                  .then(
                    if (headerItem.url.isNotBlank()) Modifier.clickable { onClickCategory(headerItem) }
                    else Modifier,
                  )
                  .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = headerItem.title,
                  style = ArchiveType.caption,
                  color = colors.inkSecondary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            } else {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                rowSpec.items.forEach { cat ->
                  Box(
                    modifier = Modifier
                      .weight(1f)
                      .clip(RoundedCornerShape(999.dp))
                      .background(colors.surface.copy(alpha = 0.94f))
                      .border(0.7.dp, colors.hairline, RoundedCornerShape(999.dp))
                      .clickable(role = Role.Button) { onClickCategory(cat) }
                      .padding(horizontal = 10.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                  ) {
                    Text(
                      text = cat.title,
                      style = ArchiveType.caption,
                      color = colors.inkPrimary,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                      textAlign = TextAlign.Center,
                    )
                  }
                }
                // 补齐末行空白占位保持整齐列宽
                val deficit = (rowSpec.targetColumns - rowSpec.items.size).coerceAtLeast(0)
                repeat(deficit) {
                  Spacer(modifier = Modifier.weight(1f))
                }
              }
            }
          }
        }
      }
    }
  }
}

private data class ExploreRowSpec(
  val items: List<ExploreCategory>,
  val targetColumns: Int,
  val isSectionHeader: Boolean = false,
)

/**
 * 将 Legado 发现分类列表按 `layout_flexBasisPercent` 与空 URL 分组标题自动排版为整行/2列/3列/4列。
 */
private fun packExploreCategoryRows(categories: List<ExploreCategory>): List<ExploreRowSpec> {
  val rows = mutableListOf<ExploreRowSpec>()
  var buffer = mutableListOf<ExploreCategory>()
  var bufferCols = 3

  fun flush() {
    if (buffer.isNotEmpty()) {
      rows += ExploreRowSpec(items = buffer.toList(), targetColumns = bufferCols)
      buffer = mutableListOf()
    }
  }

  for (cat in categories) {
    if (cat.isHeader || cat.basisPercent >= 0.78f) {
      flush()
      rows += ExploreRowSpec(items = listOf(cat), targetColumns = 1, isSectionHeader = true)
      continue
    }
    val desiredCols = when {
      cat.basisPercent in 0.38f..0.77f -> 2
      cat.basisPercent in 0.27f..0.37f -> 3
      cat.basisPercent in 0.18f..0.26f -> 4
      cat.title.length >= 7 -> 2
      else -> 3
    }
    if (buffer.isNotEmpty() && desiredCols != bufferCols) {
      flush()
    }
    bufferCols = desiredCols
    buffer += cat
    if (buffer.size >= bufferCols) {
      flush()
    }
  }
  flush()
  return rows
}

@Composable
private fun DiscoverSourceOptionRow(
  title: String,
  meta: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(ArchiveRadius.control))
      .background(if (selected) colors.surfaceRaised else colors.surface)
      .border(
        width = if (selected) 1.dp else 0.7.dp,
        color = if (selected) colors.inkPrimary else colors.hairline,
        shape = RoundedCornerShape(ArchiveRadius.control),
      )
      .clickable(onClick = onClick)
      .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = ArchiveType.cardTitle, color = colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Spacer(modifier = Modifier.height(2.dp))
      Text(meta, style = ArchiveType.indexMeta, color = colors.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (selected) {
      Spacer(modifier = Modifier.width(8.dp))
      Box(modifier = Modifier.size(6.dp).background(colors.inkPrimary))
    }
  }
}
