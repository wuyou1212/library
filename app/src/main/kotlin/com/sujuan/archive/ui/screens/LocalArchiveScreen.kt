package com.sujuan.archive.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import com.sujuan.archive.data.model.CatalogViewMode
import com.sujuan.archive.data.model.LocalImportProgress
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
 * Tab 3 · 本地页（复刻参考视频 frame_14：`03 / Local archive` + 导入/搜索钮 + 细线导入进度条 + 立体书架 + 本地书籍）。
 * 支持导入 `.txt`（UTF-8/GBK 智能分章）、`.epub`、`.cbz`/`.zip` 本地漫画归档。
 */
@Composable
fun LocalArchiveScreen(
  books: List<BookItem>,
  category: String,
  mediaFilter: MediaFilter,
  selectedIndex: Int,
  viewMode: CatalogViewMode,
  importProgress: LocalImportProgress,
  onSelectCategory: (String) -> Unit,
  onSelectMediaFilter: (MediaFilter) -> Unit,
  onSelectIndex: (Int) -> Unit,
  onToggleViewMode: () -> Unit,
  onImportFileClick: () -> Unit,
  onRemoveBook: (BookItem) -> Unit,
  onOpenBook: (BookItem) -> Unit,
  onOpenSearch: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  var showFilter by remember { mutableStateOf(false) }

  val categories = listOf("全部书籍", "TXT 文档", "EPUB 电子书", "CBZ 漫画包")

  val filteredBooks = remember(books, category, mediaFilter) {
    books.filter { book ->
      val catOk = when (category) {
        "TXT 文档" -> book.localFormat.equals("TXT", true) || (book.localFormat == "DEMO" && book.mediaType == MediaType.NOVEL)
        "EPUB 电子书" -> book.localFormat.equals("EPUB", true)
        "CBZ 漫画包" -> book.localFormat.equals("CBZ", true) || (book.localFormat == "DEMO" && book.mediaType == MediaType.COMIC)
        else -> true
      }
      val mediaOk = when (mediaFilter) {
        MediaFilter.ALL -> true
        MediaFilter.NOVEL -> book.mediaType == MediaType.NOVEL
        MediaFilter.COMIC -> book.mediaType == MediaType.COMIC
      }
      catOk && mediaOk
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
      title = "本地",
      subtitle = if (books.isEmpty()) "导入 TXT / EPUB / CBZ 离线阅读" else "共 ${books.size} 册本地档案",
      actions = {
        CircleIconAction(
          icon = ArchiveIcons.FileImport,
          contentDescription = "导入本地书籍或漫画",
          onClick = onImportFileClick,
        )
        CircleIconAction(
          icon = ArchiveIcons.Search,
          contentDescription = "全网搜索",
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
      onFilterClick = { showFilter = !showFilter },
      showFilterBadgeDot = mediaFilter != MediaFilter.ALL,
    )

    AnimatedVisibility(visible = showFilter) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        MediaFilterStrip(selected = mediaFilter, onSelect = onSelectMediaFilter)
        Text(
          text = "TXT / EPUB / CBZ",
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
        )
      }
    }

    // 复刻参考视频 frame_14 中的极简细线导入状态条
    AnimatedVisibility(visible = importProgress.isImporting) {
      val animProgress by animateFloatAsState(
        targetValue = importProgress.progress.coerceIn(0.08f, 1f),
        label = "import_progress",
      )
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = importProgress.message,
            style = ArchiveType.caption,
            color = colors.inkPrimary,
          )
          Text(
            text = "${(animProgress * 100).toInt()}%",
            style = ArchiveType.indexMeta,
            color = colors.inkMuted,
          )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(colors.hairline),
        ) {
          Box(
            modifier = Modifier
              .fillMaxWidth(animProgress)
              .fillMaxHeight()
              .background(colors.inkSecondary),
          )
        }
      }
    }

    Spacer(modifier = Modifier.height(ArchiveSpacing.sm))

    IsometricBookshelf3D(
      books = filteredBooks,
      selectedIndex = safeIndex,
      onSelectIndex = onSelectIndex,
      onOpenBook = onOpenBook,
      height = 348.dp,
      emptyTitle = "暂无本地档案",
      emptyHint = "点击右上角导入按钮，选择 TXT、EPUB 或 CBZ/ZIP 漫画包",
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
      title = "本地书籍",
      trailing = {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surface)
            .border(0.75.dp, colors.borderStrong, RoundedCornerShape(6.dp))
            .clickable(onClick = onImportFileClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
          Text(
            text = "导入文件",
            style = ArchiveType.caption,
            color = colors.inkPrimary,
          )
        }
      },
    )

    Spacer(modifier = Modifier.height(ArchiveSpacing.md))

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
          ArchiveBookListRow(
            book = book,
            onClick = { onOpenBook(book) },
            trailing = {
              Box(
                modifier = Modifier
                  .size(32.dp)
                  .clip(RoundedCornerShape(8.dp))
                  .clickable { onRemoveBook(book) },
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = ArchiveIcons.Trash,
                  contentDescription = "移除本地书籍",
                  tint = colors.inkMuted,
                  modifier = Modifier.size(16.dp),
                )
              }
            },
          )
        }
      }
    }

    Spacer(modifier = Modifier.height(ArchiveSpacing.dockClearance))
  }
}
