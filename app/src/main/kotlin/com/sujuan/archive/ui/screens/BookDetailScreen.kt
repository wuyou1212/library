package com.sujuan.archive.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.engine.SearchRelevance
import com.sujuan.archive.data.model.ArchiveSettings
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.ChapterItem
import com.sujuan.archive.ui.components.ArchiveGridBackground
import com.sujuan.archive.ui.components.ArchiveSectionHeader
import com.sujuan.archive.ui.components.BookCoverImage
import com.sujuan.archive.ui.components.ChapterFastScrollbar
import com.sujuan.archive.ui.components.CircleIconAction
import com.sujuan.archive.ui.state.DetailUiState
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType
import kotlinx.coroutines.launch

/**
 * 书籍/漫画详情页（v3）：
 * - 全网换源采用懒加载 `LazyColumn` + 后台持续搜索 + 按作品 LRU 缓存，关闭弹窗/切源/返回不再中断重搜
 * - 支持「严格同名 / 放宽匹配 / 按作者搜（解决改名书）」三种模式
 * - 当书源返回 0 章节时，提供一键「换源」「重试」「网页验证」「编辑/调试书源」快捷操作
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDetailScreen(
  state: DetailUiState,
  showGrid: Boolean,
  onBack: () -> Unit,
  onToggleShelf: (BookItem) -> Unit,
  onStartReading: (BookItem, List<ChapterItem>, Int) -> Unit,
  onToggleTocOrder: () -> Unit,
  onRequestAlternatives: (BookItem) -> Unit,
  onCancelAlternatives: () -> Unit,
  onToggleAltRelaxed: (BookItem) -> Unit,
  onSwitchSourceBook: (BookItem) -> Unit,
  onEditCurrentSource: (String) -> Unit,
  onRetryToc: (BookItem) -> Unit,
  onEnsureAlternatives: (BookItem) -> Unit = onRequestAlternatives,
  onToggleAltByAuthor: (BookItem) -> Unit = {},
  onOpenVerify: (url: String, sourceName: String, reason: String?) -> Unit = { _, _, _ -> },
  settings: ArchiveSettings = ArchiveSettings(),
  availableGroups: List<String> = listOf("全部分组"),
  sourceWeights: Map<String, Int> = emptyMap(),
  onOpenSourceManager: () -> Unit = {},
  onSetAltCheckAuthor: (Boolean, BookItem) -> Unit = { _, _ -> },
  onSetAltLoadWordCount: (Boolean, BookItem) -> Unit = { _, _ -> },
  onSetAltLoadInfo: (Boolean, BookItem) -> Unit = { _, _ -> },
  onSetAltLoadToc: (Boolean, BookItem) -> Unit = { _, _ -> },
  onSelectAltGroup: (String, BookItem) -> Unit = { _, _ -> },
  onAdjustSourceWeight: (String, Int) -> Unit = { _, _ -> },
  onDisableSourceFromAlt: (String) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  val book = state.book ?: return
  var showAltSheet by remember { mutableStateOf(false) }
  val detailListState = rememberLazyListState()

  val orderedChapters = remember(state.chapters, state.reverseOrder) {
    if (state.reverseOrder) state.chapters.asReversed() else state.chapters
  }

  val isEditableWebSource = !book.isLocal &&
    book.sourceId != "builtin:showcase" &&
    book.sourceId != "local:demo"

  ArchiveGridBackground(showGrid = showGrid, modifier = modifier) {
    Box(modifier = Modifier.fillMaxSize()) {
      LazyColumn(
        state = detailListState,
        modifier = Modifier
          .fillMaxSize()
          .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 104.dp),
      ) {
        item {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            CircleIconAction(
              icon = ArchiveIcons.ArrowBack,
              contentDescription = "返回",
              onClick = onBack,
            )
            Text(
              text = book.catalogCode,
              style = ArchiveType.indexMeta,
              color = colors.inkMuted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              if (isEditableWebSource) {
                CircleIconAction(
                  icon = ArchiveIcons.Edit,
                  contentDescription = "编辑当前书源",
                  onClick = { onEditCurrentSource(book.sourceId) },
                )
              }
              CircleIconAction(
                icon = ArchiveIcons.GlobeSource,
                contentDescription = "全网换源",
                onClick = {
                  showAltSheet = true
                  onEnsureAlternatives(book)
                },
              )
            }
          }
        }

        // 装帧书盒封面 + 标题信息
        item {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
            verticalAlignment = Alignment.Top,
          ) {
            Column(
              modifier = Modifier
                .width(116.dp)
                .clip(RoundedCornerShape(ArchiveRadius.control))
                .background(colors.bookBoardFront)
                .border(0.85.dp, colors.bookEdge, RoundedCornerShape(ArchiveRadius.control))
                .padding(8.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(book.mediaType.codePrefix, style = ArchiveType.indexMeta, color = colors.inkMuted)
                Text(
                  text = if (book.isLocal) "LOC" else "WEB",
                  style = ArchiveType.indexMeta,
                  color = colors.inkMuted,
                )
              }
              Spacer(modifier = Modifier.height(5.dp))
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .aspectRatio(2f / 3f)
                  .clip(RoundedCornerShape(4.dp))
                  .border(0.5.dp, colors.hairline, RoundedCornerShape(4.dp)),
              ) {
                BookCoverImage(book = book, modifier = Modifier.fillMaxSize())
              }
              Spacer(modifier = Modifier.height(5.dp))
              Text(
                text = book.catalogCode,
                style = ArchiveType.indexMeta,
                color = colors.inkMuted,
                maxLines = 1,
              )
            }

            Spacer(modifier = Modifier.width(ArchiveSpacing.md))

            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = book.title,
                style = ArchiveType.sectionTitle,
                color = colors.inkPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(modifier = Modifier.height(8.dp))
              Text(
                text = book.author.ifBlank { "佚名" },
                style = ArchiveType.body,
                color = colors.inkSecondary,
              )
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                text = listOf(book.mediaType.label, book.status, book.wordCount)
                  .filter { it.isNotBlank() }
                  .joinToString(" · "),
                style = ArchiveType.caption,
                color = colors.inkMuted,
              )
              Spacer(modifier = Modifier.height(6.dp))
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                  .clip(RoundedCornerShape(4.dp))
                  .clickable {
                    showAltSheet = true
                    onEnsureAlternatives(book)
                  }
                  .padding(vertical = 2.dp),
              ) {
                Text(
                  text = "来源：${book.sourceName}",
                  style = ArchiveType.indexMeta,
                  color = colors.inkMuted,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f, fill = false),
                )
                val swapBadge = when {
                  state.isSearchingAlternatives && state.altTotalSources > 0 ->
                    "换源(${state.alternativeSources.size} · ${state.altCompletedSources}/${state.altTotalSources})"
                  state.alternativeSources.isNotEmpty() ->
                    "换源(${state.alternativeSources.size})"
                  else -> null
                }
                if (swapBadge != null) {
                  Spacer(modifier = Modifier.width(6.dp))
                  Text(
                    text = swapBadge,
                    style = ArchiveType.indexMeta,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    softWrap = false,
                  )
                }
              }
              if (book.tags.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  book.tags.take(3).forEach { tag ->
                    Text(
                      text = tag,
                      style = ArchiveType.indexMeta,
                      color = colors.inkSecondary,
                      modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.surfaceSubtle)
                        .border(0.6.dp, colors.hairline, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                  }
                }
              }
            }
          }
        }

        // 简介
        if (book.description.isNotBlank()) {
          item {
            Spacer(modifier = Modifier.height(ArchiveSpacing.md))
            ArchiveSectionHeader(indexLabel = "01 / Synopsis", title = "作品简介")
            Spacer(modifier = Modifier.height(ArchiveSpacing.xs))
            Text(
              text = book.description,
              style = ArchiveType.body,
              color = colors.inkSecondary,
              modifier = Modifier.padding(horizontal = ArchiveSpacing.pageHorizontal),
            )
          }
        }

        // 目录标题
        item {
          Spacer(modifier = Modifier.height(ArchiveSpacing.xl))
          ArchiveSectionHeader(
            indexLabel = "02 / Table of contents",
            title = "目录",
            trailing = {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Text(
                  text = "${state.chapters.size} ${if (book.mediaType.codePrefix == "CM") "话" else "章"}",
                  style = ArchiveType.tabularCount,
                  color = colors.inkMuted,
                )
                Row(
                  modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.surface)
                    .border(0.75.dp, colors.hairline, RoundedCornerShape(6.dp))
                    .clickable(onClick = onToggleTocOrder)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(ArchiveIcons.SwapOrder, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(13.dp))
                  Spacer(modifier = Modifier.width(4.dp))
                  Text(
                    text = if (state.reverseOrder) "倒序" else "正序",
                    style = ArchiveType.caption,
                    color = colors.inkPrimary,
                  )
                }
              }
            },
          )
          Spacer(modifier = Modifier.height(ArchiveSpacing.sm))
        }

        when {
          state.isLoadingToc -> {
            item {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = ArchiveSpacing.xl),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                CircularProgressIndicator(
                  color = colors.inkPrimary,
                  strokeWidth = 1.6.dp,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text("正在解析章节目录（含动态页面兼容）…", style = ArchiveType.caption, color = colors.inkMuted)
              }
            }
          }
          state.error != null || orderedChapters.isEmpty() -> {
            item {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.md)
                  .clip(RoundedCornerShape(ArchiveRadius.card))
                  .background(colors.surface.copy(alpha = 0.92f))
                  .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
                  .padding(ArchiveSpacing.md),
              ) {
                val verifyUrl = state.verificationUrl
                val isVerifyError = verifyUrl != null
                Text(
                  text = state.error ?: "当前书源未返回章节目录",
                  style = ArchiveType.cardTitle,
                  color = if (isVerifyError) colors.inkPrimary else if (state.error != null) colors.statusError else colors.inkPrimary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                val hintMsg = when {
                  isVerifyError -> "该站点需要登录或完成人机安全验证。点击下方「去登录 / 验证」在内置网页手动完成后将自动同步 Cookie 并重试。"
                  state.error?.startsWith("HTTP 404") == true -> {
                    val q = state.swapQueryHint.ifBlank { book.title }
                    "原书源该条目链接已失效（404），已自动尝试主域与路径回退。建议使用「精准换源」以「$q」匹配其他可用书源，或点「网页打开」核实站点。"
                  }
                  else -> "第三方站点可能改版、需登录或开启了人机验证。你可以直接全网换源、在网页窗口登录验证，或调试书源规则。"
                }
                Text(
                  text = hintMsg,
                  style = ArchiveType.caption,
                  color = colors.inkSecondary,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  if (verifyUrl != null) {
                    Box(
                      modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.primaryButtonBg)
                        .clickable {
                          onOpenVerify(verifyUrl, book.sourceName, state.error)
                        }
                        .padding(horizontal = 13.dp, vertical = 8.dp),
                    ) {
                      Text("去登录 / 验证", style = ArchiveType.caption, color = colors.primaryButtonFg)
                    }
                  }
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(8.dp))
                      .background(if (isVerifyError) colors.surfaceSubtle else colors.primaryButtonBg)
                      .then(if (isVerifyError) Modifier.border(0.75.dp, colors.borderStrong, RoundedCornerShape(8.dp)) else Modifier)
                      .clickable {
                        showAltSheet = true
                        onEnsureAlternatives(book)
                      }
                      .padding(horizontal = 13.dp, vertical = 8.dp),
                  ) {
                    Text(
                      text = "精准换源",
                      style = ArchiveType.caption,
                      color = if (isVerifyError) colors.inkPrimary else colors.primaryButtonFg,
                    )
                  }
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(8.dp))
                      .background(colors.surfaceSubtle)
                      .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
                      .clickable { onRetryToc(book) }
                      .padding(horizontal = 11.dp, vertical = 8.dp),
                  ) {
                    Text("重试", style = ArchiveType.caption, color = colors.inkPrimary)
                  }
                  if (isEditableWebSource && !isVerifyError && book.bookUrl.startsWith("http")) {
                    Box(
                      modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceSubtle)
                        .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
                        .clickable {
                          onOpenVerify(book.bookUrl.substringBefore(",{"), book.sourceName, state.error)
                        }
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                    ) {
                      Text("网页验证", style = ArchiveType.caption, color = colors.inkPrimary)
                    }
                  }
                  if (isEditableWebSource && isVerifyError) {
                    Box(
                      modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surfaceSubtle)
                        .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
                        .clickable { onEditCurrentSource(book.sourceId) }
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                    ) {
                      Text("调试", style = ArchiveType.caption, color = colors.inkPrimary)
                    }
                  }
                }
                if (isEditableWebSource && !isVerifyError) {
                  Spacer(modifier = Modifier.height(8.dp))
                  Text(
                    text = "编辑/调试「${book.sourceName}」目录规则 ›",
                    style = ArchiveType.indexMeta,
                    color = colors.inkMuted,
                    modifier = Modifier.clickable { onEditCurrentSource(book.sourceId) },
                  )
                }
              }
            }
          }
          else -> {
            itemsIndexed(
              items = orderedChapters,
              key = { i, ch -> "$i:${ch.index}:${ch.url}" },
            ) { _, ch ->
              val isLastRead = ch.index == book.lastReadChapterIndex && book.lastReadAt > 0L
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable { onStartReading(book, state.chapters, ch.index) }
                  .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = String.format("%03d", ch.index + 1),
                  style = ArchiveType.indexMeta,
                  color = if (isLastRead) colors.inkPrimary else colors.inkMuted,
                  modifier = Modifier.width(36.dp),
                )
                Text(
                  text = ch.title,
                  style = ArchiveType.body,
                  color = if (isLastRead) colors.inkPrimary else colors.inkSecondary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                if (ch.wordHint.isNotBlank()) {
                  Spacer(modifier = Modifier.width(8.dp))
                  Text(text = ch.wordHint, style = ArchiveType.indexMeta, color = colors.inkMuted)
                }
                if (isLastRead) {
                  Spacer(modifier = Modifier.width(8.dp))
                  Box(modifier = Modifier.size(5.dp).background(colors.inkPrimary))
                }
              }
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = ArchiveSpacing.pageHorizontal)
                  .height(0.6.dp)
                  .background(colors.hairline),
              )
            }
          }
        }
      }

      // 长目录右侧快速拖拽滚动条（>= 15 章自动激活，千章小说秒速直达）
      if (orderedChapters.size >= 15 && !state.isLoadingToc) {
        ChapterFastScrollbar(
          listState = detailListState,
          totalCount = orderedChapters.size,
          itemIndexOffset = 3,
          labelForIndex = { idx ->
            val ch = orderedChapters.getOrNull(idx)
            if (ch != null) "${ch.index + 1} · ${ch.title}" else "${idx + 1}"
          },
          thumbColor = colors.inkPrimary,
          trackColor = colors.hairline,
          bubbleBg = colors.primaryButtonBg,
          bubbleFg = colors.primaryButtonFg,
          bubbleBorder = colors.borderStrong,
          modifier = Modifier
            .align(Alignment.CenterEnd)
            .statusBarsPadding()
            .padding(top = 64.dp, bottom = 92.dp),
        )
      }

      // 底部操作栏（1 主 + 1 次）
      Row(
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
          .background(colors.background.copy(alpha = 0.96f))
          .border(0.75.dp, colors.hairline)
          .navigationBarsPadding()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(ArchiveSpacing.sm),
      ) {
        Row(
          modifier = Modifier
            .weight(0.95f)
            .height(46.dp)
            .clip(RoundedCornerShape(ArchiveRadius.control))
            .background(colors.surface)
            .border(0.85.dp, colors.borderStrong, RoundedCornerShape(ArchiveRadius.control))
            .clickable { onToggleShelf(book) },
          horizontalArrangement = Arrangement.Center,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = if (book.inShelf) ArchiveIcons.Check else ArchiveIcons.Bookmark,
            contentDescription = null,
            tint = colors.inkPrimary,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = if (book.inShelf) "已在书架" else "加入书架",
            style = ArchiveType.control,
            color = colors.inkPrimary,
          )
        }

        Box(
          modifier = Modifier
            .weight(1.35f)
            .height(46.dp)
            .clip(RoundedCornerShape(ArchiveRadius.control))
            .background(colors.primaryButtonBg)
            .clickable {
              if (state.chapters.isNotEmpty()) {
                val targetIdx = if (book.lastReadAt > 0L) book.lastReadChapterIndex else 0
                onStartReading(book, state.chapters, targetIdx)
              } else if (!state.isLoadingToc) {
                showAltSheet = true
                onEnsureAlternatives(book)
              }
            },
          contentAlignment = Alignment.Center,
        ) {
          val label = when {
            state.isLoadingToc -> "目录加载中…"
            state.chapters.isEmpty() -> "换源阅读"
            book.lastReadAt > 0L -> "继续阅读 · 第 ${book.lastReadChapterIndex + 1} ${if (book.mediaType.codePrefix == "CM") "话" else "章"}"
            else -> "开始阅读"
          }
          Text(text = label, style = ArchiveType.control, color = colors.primaryButtonFg)
        }
      }
    }
  }

  if (showAltSheet) {
    AlternativeSourcesSheet(
      book = book,
      state = state,
      settings = settings,
      availableGroups = availableGroups,
      sourceWeights = sourceWeights,
      onDismiss = { showAltSheet = false },
      onStop = onCancelAlternatives,
      onRefresh = { onRequestAlternatives(book) },
      onToggleRelaxed = { onToggleAltRelaxed(book) },
      onToggleByAuthor = { onToggleAltByAuthor(book) },
      onOpenSourceManager = {
        showAltSheet = false
        onOpenSourceManager()
      },
      onSetCheckAuthor = { onSetAltCheckAuthor(it, book) },
      onSetLoadWordCount = { onSetAltLoadWordCount(it, book) },
      onSetLoadInfo = { onSetAltLoadInfo(it, book) },
      onSetLoadToc = { onSetAltLoadToc(it, book) },
      onSelectGroup = { onSelectAltGroup(it, book) },
      onAdjustWeight = onAdjustSourceWeight,
      onDisableSource = onDisableSourceFromAlt,
      onEditSource = { srcUrl ->
        showAltSheet = false
        onEditCurrentSource(srcUrl)
      },
      onSelectCandidate = { candidate ->
        showAltSheet = false
        onSwitchSourceBook(candidate)
      },
    )
  }
}

/**
 * 复用型「Legado 级全功能换源」底部抽屉（详情页与阅读器共用）：
 * - 顶栏：书名/作者 + 站内过滤搜索 + 停止/继续 + 更多菜单（书源管理 / 刷新列表 / 校验作者 / 加载字数 / 加载详情页 / 加载目录 / 分组 / 关闭）
 * - 列表项：左侧 👍 置顶 / 👎 降权，中间展示书源名、章节数/字数标签与最新章节，长按支持停用或编辑该源
 * - 底栏：常驻显示当前在用书源名 + ▲ 顶部 / ▼ 底部 快捷定位按钮
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AlternativeSourcesSheet(
  book: BookItem,
  state: DetailUiState,
  onDismiss: () -> Unit,
  onStop: () -> Unit,
  onRefresh: () -> Unit,
  onToggleRelaxed: () -> Unit,
  onSelectCandidate: (BookItem) -> Unit,
  onToggleByAuthor: (() -> Unit)? = null,
  settings: ArchiveSettings = ArchiveSettings(),
  availableGroups: List<String> = listOf("全部分组"),
  sourceWeights: Map<String, Int> = emptyMap(),
  onOpenSourceManager: () -> Unit = {},
  onSetCheckAuthor: (Boolean) -> Unit = {},
  onSetLoadWordCount: (Boolean) -> Unit = {},
  onSetLoadInfo: (Boolean) -> Unit = {},
  onSetLoadToc: (Boolean) -> Unit = {},
  onSelectGroup: (String) -> Unit = {},
  onAdjustWeight: (String, Int) -> Unit = { _, _ -> },
  onDisableSource: (String) -> Unit = {},
  onEditSource: (String) -> Unit = {},
) {
  val colors = ArchiveTheme.colors
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val listState = rememberLazyListState()
  val scope = rememberCoroutineScope()

  var showInlineFilter by remember { mutableStateOf(false) }
  var filterKeyword by remember { mutableStateOf("") }
  var menuExpanded by remember { mutableStateOf(false) }
  var showGroupSubmenu by remember { mutableStateOf(false) }
  var actionTarget by remember { mutableStateOf<BookItem?>(null) }

  val cleanAuthor = remember(book.author) { SearchRelevance.sanitizeAuthor(book.author) }
  val canSearchAuthor = remember(book.author) {
    onToggleByAuthor != null && SearchRelevance.isMeaningfulAuthor(book.author)
  }

  val visibleCandidates = remember(state.alternativeSources, filterKeyword) {
    val q = filterKeyword.trim()
    if (q.isEmpty()) state.alternativeSources
    else state.alternativeSources.filter {
      it.sourceName.contains(q, ignoreCase = true) ||
        it.latestChapter.contains(q, ignoreCase = true) ||
        it.title.contains(q, ignoreCase = true) ||
        it.author.contains(q, ignoreCase = true)
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = colors.background,
    contentColor = colors.inkPrimary,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 380.dp, max = 660.dp)
        .navigationBarsPadding(),
    ) {
      // ===== 1. 图 1 同款素笺风顶栏：全网换源大标题 + 匹配进度 + 停止/刷新 + 过滤/更多菜单 =====
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "全网换源",
            style = ArchiveType.sectionTitle,
            color = colors.inkPrimary,
          )
          Spacer(modifier = Modifier.height(3.dp))
          val matchProgress = buildString {
            append("匹配「${book.title}」")
            if (state.isSearchingAlternatives && state.altTotalSources > 0) {
              append(" · ${state.altCompletedSources}/${state.altTotalSources} 源")
            } else {
              append(" · 共 ${visibleCandidates.size} 个可用源")
            }
          }
          Text(
            text = matchProgress,
            style = ArchiveType.indexMeta,
            color = colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Spacer(modifier = Modifier.width(8.dp))
        // 图 1 右上角「停止 / 刷新」圆角方钮
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceRaised)
            .border(0.75.dp, colors.hairline, RoundedCornerShape(10.dp))
            .clickable { if (state.isSearchingAlternatives) onStop() else onRefresh() }
            .padding(horizontal = 13.dp, vertical = 7.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = if (state.isSearchingAlternatives) "停止" else "刷新",
            style = ArchiveType.caption,
            fontWeight = FontWeight.Medium,
            color = colors.inkPrimary,
            softWrap = false,
          )
        }
        Spacer(modifier = Modifier.width(6.dp))
        // 站内过滤图标
        Box(
          modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (showInlineFilter) colors.primaryButtonBg else colors.surfaceRaised)
            .border(0.75.dp, colors.hairline, RoundedCornerShape(10.dp))
            .clickable {
              showInlineFilter = !showInlineFilter
              if (!showInlineFilter) filterKeyword = ""
            },
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = ArchiveIcons.Search,
            contentDescription = "筛选结果",
            tint = if (showInlineFilter) colors.primaryButtonFg else colors.inkPrimary,
            modifier = Modifier.size(16.dp),
          )
        }
        Spacer(modifier = Modifier.width(4.dp))
        // 更多选项菜单（保留全部 Legado 8 项高级选项）
        Box {
          Box(
            modifier = Modifier
              .size(34.dp)
              .clip(RoundedCornerShape(10.dp))
              .background(colors.surfaceRaised)
              .border(0.75.dp, colors.hairline, RoundedCornerShape(10.dp))
              .clickable {
                showGroupSubmenu = false
                menuExpanded = true
              },
            contentAlignment = Alignment.Center,
          ) {
            Icon(ArchiveIcons.MoreVert, contentDescription = "更多选项", tint = colors.inkPrimary, modifier = Modifier.size(16.dp))
          }
          DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = {
              menuExpanded = false
              showGroupSubmenu = false
            },
            modifier = Modifier.background(colors.surface),
          ) {
            if (!showGroupSubmenu) {
              DropdownMenuItem(
                text = { Text("书源管理", style = ArchiveType.body, color = colors.inkPrimary) },
                onClick = {
                  menuExpanded = false
                  onOpenSourceManager()
                },
              )
              DropdownMenuItem(
                text = { Text("刷新列表", style = ArchiveType.body, color = colors.inkPrimary) },
                onClick = {
                  menuExpanded = false
                  onRefresh()
                },
              )
              HorizontalDivider(color = colors.hairline)
              AltMenuCheckItem(
                label = "校验作者",
                checked = settings.altCheckAuthor,
                onToggle = { onSetCheckAuthor(!settings.altCheckAuthor) },
              )
              AltMenuCheckItem(
                label = "加载字数",
                checked = settings.altLoadWordCount,
                onToggle = { onSetLoadWordCount(!settings.altLoadWordCount) },
              )
              AltMenuCheckItem(
                label = "加载详情页",
                checked = settings.altLoadInfo,
                onToggle = { onSetLoadInfo(!settings.altLoadInfo) },
              )
              AltMenuCheckItem(
                label = "加载目录",
                checked = settings.altLoadToc,
                onToggle = { onSetLoadToc(!settings.altLoadToc) },
              )
              HorizontalDivider(color = colors.hairline)
              DropdownMenuItem(
                text = {
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Text(
                      text = if (state.altGroupFilter == "全部分组") "分组" else "分组 · ${state.altGroupFilter}",
                      style = ArchiveType.body,
                      color = colors.inkPrimary,
                    )
                    Icon(ArchiveIcons.ChevronRight, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(15.dp))
                  }
                },
                onClick = { showGroupSubmenu = true },
              )
              DropdownMenuItem(
                text = { Text("关闭", style = ArchiveType.body, color = colors.inkSecondary) },
                onClick = {
                  menuExpanded = false
                  onDismiss()
                },
              )
            } else {
              DropdownMenuItem(
                text = { Text("‹ 返回菜单", style = ArchiveType.caption, color = colors.inkMuted) },
                onClick = { showGroupSubmenu = false },
              )
              HorizontalDivider(color = colors.hairline)
              availableGroups.take(24).forEach { grp ->
                val active = grp == state.altGroupFilter
                DropdownMenuItem(
                  text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                      Text(
                        text = grp,
                        style = ArchiveType.body,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) colors.inkPrimary else colors.inkSecondary,
                        modifier = Modifier.weight(1f),
                      )
                      if (active) Icon(ArchiveIcons.Check, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(14.dp))
                    }
                  },
                  onClick = {
                    menuExpanded = false
                    showGroupSubmenu = false
                    onSelectGroup(grp)
                  },
                )
              }
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(8.dp))

      // ===== 2. 模式状态行（还原图 1：严格同名（已屏蔽无关书） + 搜作者 / 放宽匹配） =====
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        val modeLabel = buildString {
          append(
            when {
              state.altByAuthor -> "按作者检索「$cleanAuthor」"
              state.altRelaxedMatch -> "放宽匹配（含相近书名）"
              else -> "严格同名（已屏蔽无关书）"
            },
          )
          if (state.altGroupFilter != "全部分组") append(" · ${state.altGroupFilter}")
          if (settings.altCheckAuthor) append(" · 校验作者")
        }
        Text(
          text = modeLabel,
          style = ArchiveType.caption,
          fontWeight = FontWeight.Medium,
          color = colors.inkPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          if (canSearchAuthor) {
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (state.altByAuthor) colors.primaryButtonBg else colors.surface)
                .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
                .clickable { onToggleByAuthor?.invoke() }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
              Text(
                text = if (state.altByAuthor) "搜书名" else "搜作者",
                style = ArchiveType.indexMeta,
                color = if (state.altByAuthor) colors.primaryButtonFg else colors.inkPrimary,
                softWrap = false,
              )
            }
          }
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(8.dp))
              .background(if (state.altRelaxedMatch && !state.altByAuthor) colors.primaryButtonBg else colors.surface)
              .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
              .clickable(onClick = onToggleRelaxed)
              .padding(horizontal = 10.dp, vertical = 5.dp),
          ) {
            Text(
              text = if (state.altRelaxedMatch && !state.altByAuthor) "精确同名" else "放宽匹配",
              style = ArchiveType.indexMeta,
              color = if (state.altRelaxedMatch && !state.altByAuthor) colors.primaryButtonFg else colors.inkPrimary,
              softWrap = false,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(6.dp))
      Text(
        text = "关闭窗口后将在后台继续搜索并保留结果 · 长按卡片可加权或编辑规则",
        style = ArchiveType.indexMeta,
        color = colors.inkMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = ArchiveSpacing.pageHorizontal),
      )
      Spacer(modifier = Modifier.height(8.dp))

      // 细线实时进度条（图 1 同款居中通栏极细进度条）
      if (state.isSearchingAlternatives && state.altTotalSources > 0) {
        val ratio = (state.altCompletedSources.toFloat() / state.altTotalSources.coerceAtLeast(1)).coerceIn(0.04f, 1f)
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal)
            .height(2.5.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(colors.hairline),
        ) {
          Box(
            modifier = Modifier
              .fillMaxWidth(ratio)
              .fillMaxHeight()
              .clip(RoundedCornerShape(999.dp))
              .background(colors.inkPrimary),
          )
        }
      } else {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal)
            .height(0.75.dp)
            .background(colors.hairline),
        )
      }

      // 站内筛选搜索框（点顶栏放大镜展开）
      if (showInlineFilter) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 8.dp)
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surface)
            .border(0.75.dp, colors.borderStrong, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(ArchiveIcons.Search, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(14.dp))
          Spacer(modifier = Modifier.width(6.dp))
          BasicTextField(
            value = filterKeyword,
            onValueChange = { filterKeyword = it },
            singleLine = true,
            textStyle = ArchiveType.caption.copy(color = colors.inkPrimary),
            cursorBrush = SolidColor(colors.inkPrimary),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
              if (filterKeyword.isEmpty()) Text("过滤书源名或最新章节…", style = ArchiveType.caption, color = colors.inkMuted)
              inner()
            },
          )
          if (filterKeyword.isNotEmpty()) {
            Text(
              text = "清空",
              style = ArchiveType.indexMeta,
              color = colors.inkMuted,
              modifier = Modifier.clickable { filterKeyword = "" },
            )
          }
        }
      }

      // ===== 3. 候选书源圆角封面卡片列表（完全还原图 1 精致卡片展示） =====
      if (visibleCandidates.isEmpty()) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
          contentAlignment = Alignment.Center,
        ) {
          if (state.isSearchingAlternatives) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              CircularProgressIndicator(color = colors.inkPrimary, strokeWidth = 1.6.dp, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(10.dp))
              Text(
                text = if (state.altByAuthor) "正在检索作者「$cleanAuthor」…" else "正在并发匹配同名书源…",
                style = ArchiveType.caption,
                color = colors.inkMuted,
              )
            }
          } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 24.dp)) {
              Text(
                text = if (filterKeyword.isNotBlank()) "没有匹配「$filterKeyword」的换源结果" else "暂未找到其他匹配书源",
                style = ArchiveType.body,
                color = colors.inkMuted,
              )
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text = "可尝试切换「搜作者 / 放宽匹配」，或点击右上角 ⋮ 调整分组与校验规则",
                style = ArchiveType.indexMeta,
                color = colors.inkSecondary,
              )
            }
          }
        }
      } else {
        LazyColumn(
          state = listState,
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
          contentPadding = PaddingValues(horizontal = ArchiveSpacing.pageHorizontal, vertical = 10.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          itemsIndexed(
            items = visibleCandidates,
            key = { i, item -> "$i:${item.sourceId}:${item.bookUrl}" },
          ) { _, candidate ->
            val itemKey = "${candidate.sourceId}|${candidate.bookUrl}"
            val chapCount = state.altChapterCounts[itemKey]
            val wordHint = state.altWordCounts[itemKey] ?: candidate.wordCount
            val weight = sourceWeights[candidate.sourceId] ?: 0
            val isCurrent = candidate.sourceId == book.sourceId

            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(ArchiveRadius.card))
                .background(if (isCurrent) colors.surfaceRaised else colors.surface)
                .border(
                  width = if (isCurrent) 1.dp else 0.75.dp,
                  color = if (isCurrent) colors.borderStrong else colors.hairline,
                  shape = RoundedCornerShape(ArchiveRadius.card),
                )
                .combinedClickable(
                  onClick = { onSelectCandidate(candidate) },
                  onLongClick = { actionTarget = candidate },
                )
                .padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              // 左侧 2:3 精致封面图（图 1 同款）
              Box(
                modifier = Modifier
                  .width(52.dp)
                  .aspectRatio(2f / 3f)
                  .clip(RoundedCornerShape(8.dp))
                  .background(colors.surfaceSubtle)
                  .border(0.6.dp, colors.hairline, RoundedCornerShape(8.dp)),
              ) {
                BookCoverImage(
                  book = candidate,
                  modifier = Modifier.fillMaxSize(),
                )
              }
              Spacer(modifier = Modifier.width(12.dp))
              // 中间：书名 + 类型徽章 / 作者·状态 / 最新章 / 编号·书源名
              Column(modifier = Modifier.weight(1f)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = candidate.title,
                    style = ArchiveType.cardTitle,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                  )
                  Text(
                    text = candidate.mediaType.label,
                    style = ArchiveType.indexMeta,
                    color = colors.inkSecondary,
                    modifier = Modifier
                      .clip(RoundedCornerShape(5.dp))
                      .background(colors.surfaceSubtle)
                      .border(0.5.dp, colors.hairline, RoundedCornerShape(5.dp))
                      .padding(horizontal = 5.dp, vertical = 1.dp),
                  )
                  if (isCurrent) {
                    Text(
                      text = "当前",
                      style = ArchiveType.indexMeta,
                      color = colors.primaryButtonFg,
                      modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(colors.primaryButtonBg)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                  }
                }
                Spacer(modifier = Modifier.height(4.dp))
                val authorMeta = buildList {
                  val auth = SearchRelevance.sanitizeAuthor(candidate.author).ifBlank { candidate.author }
                  if (auth.isNotBlank()) add(auth)
                  if (candidate.status.isNotBlank()) add(candidate.status)
                  if (chapCount != null && chapCount > 0) add("${chapCount}章")
                  if (wordHint.isNotBlank()) add(wordHint)
                }.joinToString(" · ")
                if (authorMeta.isNotBlank()) {
                  Text(
                    text = authorMeta,
                    style = ArchiveType.caption,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Spacer(modifier = Modifier.height(3.dp))
                }
                if (candidate.latestChapter.isNotBlank()) {
                  Text(
                    text = "最新：${candidate.latestChapter}",
                    style = ArchiveType.caption,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Spacer(modifier = Modifier.height(3.dp))
                }
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                  Text(
                    text = "${candidate.catalogCode} · ${candidate.sourceName}",
                    style = ArchiveType.indexMeta,
                    color = colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                  )
                  if (weight != 0) {
                    Text(
                      text = if (weight > 0) "+$weight" else "$weight",
                      style = ArchiveType.indexMeta,
                      color = if (weight > 0) colors.statusOk else colors.statusError,
                    )
                  }
                }
              }
              Spacer(modifier = Modifier.width(8.dp))
              if (isCurrent) {
                Icon(ArchiveIcons.Check, contentDescription = "当前源", tint = colors.inkPrimary, modifier = Modifier.size(16.dp))
              } else {
                Text(
                  text = "↗",
                  style = ArchiveType.cardTitle,
                  color = colors.inkMuted,
                )
              }
            }
          }
        }
      }

      // 长按某张卡片弹出的快捷操作条（置顶加权 / 降权 / 编辑规则 / 停用此源）
      actionTarget?.let { target ->
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .border(0.75.dp, colors.hairline)
            .padding(horizontal = 14.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = target.sourceName,
            style = ArchiveType.caption,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              text = "加权",
              style = ArchiveType.indexMeta,
              color = colors.statusOk,
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(colors.statusOk.copy(alpha = 0.12f))
                .clickable {
                  onAdjustWeight(target.sourceId, 5)
                  actionTarget = null
                }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Text(
              text = "降权",
              style = ArchiveType.indexMeta,
              color = colors.inkSecondary,
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceRaised)
                .clickable {
                  onAdjustWeight(target.sourceId, -5)
                  actionTarget = null
                }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Text(
              text = "编辑",
              style = ArchiveType.indexMeta,
              color = colors.inkPrimary,
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceRaised)
                .clickable {
                  actionTarget = null
                  onEditSource(target.sourceId)
                }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Text(
              text = "停用",
              style = ArchiveType.indexMeta,
              color = colors.statusError,
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(colors.statusError.copy(alpha = 0.12f))
                .clickable {
                  actionTarget = null
                  onDisableSource(target.sourceId)
                }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            )
          }
        }
      }

      // ===== 3. 底部当前书源快捷栏 + ▲ 顶部 / ▼ 底部 定位键（完全复刻 Legado 换源底栏） =====
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .background(colors.surfaceRaised)
          .border(0.6.dp, colors.hairline)
          .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "当前：${book.sourceName}",
          style = ArchiveType.caption,
          color = colors.inkPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(6.dp))
              .clickable {
                if (visibleCandidates.isNotEmpty()) scope.launch { listState.animateScrollToItem(0) }
              }
              .padding(horizontal = 8.dp, vertical = 4.dp),
          ) {
            Text("▲", style = ArchiveType.caption, color = colors.inkPrimary)
          }
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(6.dp))
              .clickable {
                if (visibleCandidates.isNotEmpty()) scope.launch { listState.animateScrollToItem(visibleCandidates.lastIndex) }
              }
              .padding(horizontal = 8.dp, vertical = 4.dp),
          ) {
            Text("▼", style = ArchiveType.caption, color = colors.inkPrimary)
          }
        }
      }
    }
  }
}

@Composable
private fun AltMenuCheckItem(
  label: String,
  checked: Boolean,
  onToggle: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  DropdownMenuItem(
    text = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(text = label, style = ArchiveType.body, color = colors.inkPrimary)
        Spacer(modifier = Modifier.width(12.dp))
        Checkbox(
          checked = checked,
          onCheckedChange = null,
          colors = CheckboxDefaults.colors(
            checkedColor = colors.inkPrimary,
            uncheckedColor = colors.inkMuted,
            checkmarkColor = colors.background,
          ),
          modifier = Modifier.size(18.dp),
        )
      }
    },
    onClick = onToggle,
  )
}
