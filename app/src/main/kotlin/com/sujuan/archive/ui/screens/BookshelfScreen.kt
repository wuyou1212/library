package com.sujuan.archive.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.BookSortOption
import com.sujuan.archive.data.model.CatalogViewMode
import com.sujuan.archive.data.model.MediaFilter
import com.sujuan.archive.data.model.MediaType
import com.sujuan.archive.ui.components.ArchiveBookGrid
import com.sujuan.archive.ui.components.ArchiveBookListRow
import com.sujuan.archive.ui.components.ArchiveFilterToolbar
import com.sujuan.archive.ui.components.ArchivePageHeader
import com.sujuan.archive.ui.components.ArchiveSectionHeader
import com.sujuan.archive.ui.components.CircleIconAction
import com.sujuan.archive.ui.components.IsometricBookshelf3D
import com.sujuan.archive.ui.components.MediaFilterStrip
import com.sujuan.archive.ui.components.SelectedBookMetaBar
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

/**
 * Tab 2 · 书架页（复刻参考视频 frame_09：`02 / Personal archive` + 历史/搜索钮 + 立体书架 + 图书列表）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookshelfScreen(
  books: List<BookItem>,
  historyBooks: List<BookItem>,
  category: String,
  mediaFilter: MediaFilter,
  sortOption: BookSortOption,
  selectedIndex: Int,
  viewMode: CatalogViewMode,
  onSelectCategory: (String) -> Unit,
  onSelectMediaFilter: (MediaFilter) -> Unit,
  onSelectSort: (BookSortOption) -> Unit,
  onSelectIndex: (Int) -> Unit,
  onToggleViewMode: () -> Unit,
  onOpenBook: (BookItem) -> Unit,
  onOpenSearch: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  var showFilterPanel by remember { mutableStateOf(false) }
  var showHistorySheet by remember { mutableStateOf(false) }

  val categories = remember(books) {
    val dynamic = books.map { it.shelfGroup.ifBlank { "未分类" } }.distinct()
    (listOf("全部藏书", "未分类") + dynamic).distinct()
  }

  val filteredBooks = remember(books, category, mediaFilter, sortOption) {
    val base = books.filter { book ->
      val catOk = category == "全部藏书" || book.shelfGroup.ifBlank { "未分类" } == category
      val mediaOk = when (mediaFilter) {
        MediaFilter.ALL -> true
        MediaFilter.NOVEL -> book.mediaType == MediaType.NOVEL
        MediaFilter.COMIC -> book.mediaType == MediaType.COMIC
      }
      catOk && mediaOk
    }
    when (sortOption) {
      BookSortOption.RECENT_READ -> base.sortedByDescending { it.lastReadAt }
      BookSortOption.RECENT_ADDED -> base.sortedByDescending { it.addedAt }
      BookSortOption.TITLE_ASC -> base.sortedBy { it.title }
      BookSortOption.CATALOG_CODE -> base.sortedBy { it.catalogCode }
    }
  }

  val safeIndex = selectedIndex.coerceIn(0, (filteredBooks.size - 1).coerceAtLeast(0))
  val activeBook = filteredBooks.getOrNull(safeIndex)

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
  ) {
    ArchivePageHeader(
      title = "书架",
      subtitle = if (books.isEmpty()) "个人藏书与阅读进度" else "共 ${books.size} 本收藏",
      actions = {
        CircleIconAction(
          icon = ArchiveIcons.Clock,
          contentDescription = "阅读历史",
          onClick = { showHistorySheet = true },
        )
        CircleIconAction(
          icon = ArchiveIcons.Search,
          contentDescription = "搜索书籍",
          onClick = onOpenSearch,
        )
      },
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.sm))

    ArchiveSectionHeader(
      indexLabel = "Collection / Region",
      title = "立体书架",
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.md))

    ArchiveFilterToolbar(
      currentCategory = category,
      categories = categories,
      onSelectCategory = onSelectCategory,
      bookCount = filteredBooks.size,
      viewMode = viewMode,
      onToggleViewMode = onToggleViewMode,
      onFilterClick = { showFilterPanel = !showFilterPanel },
      showFilterBadgeDot = mediaFilter != MediaFilter.ALL || sortOption != BookSortOption.RECENT_READ,
    )

    AnimatedVisibility(visible = showFilterPanel) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(ArchiveSpacing.xs),
      ) {
        MediaFilterStrip(selected = mediaFilter, onSelect = onSelectMediaFilter)
        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          BookSortOption.entries.forEach { opt ->
            val active = opt == sortOption
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(if (active) colors.primaryButtonBg else colors.surface)
                .border(0.75.dp, colors.hairline, RoundedCornerShape(6.dp))
                .clickable { onSelectSort(opt) }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
              Text(
                text = opt.label,
                style = ArchiveType.caption,
                color = if (active) colors.primaryButtonFg else colors.inkSecondary,
              )
            }
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(ArchiveSpacing.md))

    IsometricBookshelf3D(
      books = filteredBooks,
      selectedIndex = safeIndex,
      onSelectIndex = onSelectIndex,
      onOpenBook = onOpenBook,
      height = 348.dp,
      emptyTitle = "当前分组为空",
      emptyHint = "去「发现」或全网搜索收藏你喜欢的小说与漫画",
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.sm))

    SelectedBookMetaBar(
      book = activeBook,
      currentIndex = safeIndex,
      totalCount = filteredBooks.size,
      onPrevious = {
        if (filteredBooks.isNotEmpty()) {
          onSelectIndex(if (safeIndex == 0) filteredBooks.lastIndex else safeIndex - 1)
        }
      },
      onNext = {
        if (filteredBooks.isNotEmpty()) {
          onSelectIndex((safeIndex + 1) % filteredBooks.size)
        }
      },
      onOpenBook = onOpenBook,
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.xl))

    ArchiveSectionHeader(
      indexLabel = "Collection / Region",
      title = "图书列表",
      trailing = {
        Text(
          text = "${filteredBooks.size} 册",
          style = ArchiveType.tabularCount,
          color = colors.inkMuted,
        )
      },
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.md))

    if (filteredBooks.isNotEmpty()) {
      if (viewMode == CatalogViewMode.GRID) {
        ArchiveBookGrid(books = filteredBooks, onOpenBook = onOpenBook, columns = 3)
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
    }

    Spacer(modifier = Modifier.height(ArchiveSpacing.dockClearance))
  }

  if (showHistorySheet) {
    ModalBottomSheet(
      onDismissRequest = { showHistorySheet = false },
      containerColor = colors.background,
      contentColor = colors.inkPrimary,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal)
          .padding(bottom = ArchiveSpacing.xxl),
      ) {
        Text(text = "最近阅读", style = ArchiveType.sectionTitle, color = colors.inkPrimary)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "Reading log · ${historyBooks.size} 条记录",
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
        )
        Spacer(modifier = Modifier.height(ArchiveSpacing.md))
        if (historyBooks.isEmpty()) {
          Text(
            text = "暂无阅读记录",
            style = ArchiveType.body,
            color = colors.inkMuted,
            modifier = Modifier.padding(vertical = ArchiveSpacing.xl),
          )
        } else {
          Column(verticalArrangement = Arrangement.spacedBy(ArchiveSpacing.sm)) {
            historyBooks.take(10).forEach { item ->
              ArchiveBookListRow(
                book = item.copy(
                  description = if (item.lastReadChapterTitle.isNotBlank()) {
                    "上次读至：${item.lastReadChapterTitle}"
                  } else item.description,
                ),
                onClick = {
                  showHistorySheet = false
                  onOpenBook(item)
                },
              )
            }
          }
        }
      }
    }
  }
}
