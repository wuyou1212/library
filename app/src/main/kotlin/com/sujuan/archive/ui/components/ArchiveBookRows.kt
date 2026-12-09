package com.sujuan.archive.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.CatalogViewMode
import com.sujuan.archive.data.model.MediaFilter
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

/**
 * 复刻参考视频的工具筛选条：
 * 左侧宽纸感分类下拉条 + 中右 `tabular-nums` 册数 + 筛选钮 + 视图切换钮。
 */
@Composable
fun ArchiveFilterToolbar(
  currentCategory: String,
  categories: List<String>,
  onSelectCategory: (String) -> Unit,
  bookCount: Int,
  viewMode: CatalogViewMode,
  onToggleViewMode: () -> Unit,
  onFilterClick: () -> Unit,
  modifier: Modifier = Modifier,
  showFilterBadgeDot: Boolean = false,
) {
  val colors = ArchiveTheme.colors
  var menuExpanded by remember { mutableStateOf(false) }

  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = ArchiveSpacing.pageHorizontal),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(modifier = Modifier.weight(1f)) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(40.dp)
          .clip(RoundedCornerShape(ArchiveRadius.control))
          .background(colors.surface.copy(alpha = 0.88f))
          .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.control))
          .clickable(role = Role.DropdownList) { menuExpanded = true }
          .padding(horizontal = ArchiveSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = ArchiveIcons.LocalFolder,
          contentDescription = null,
          tint = colors.inkPrimary,
          modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(ArchiveSpacing.xs))
        Text(
          text = currentCategory,
          style = ArchiveType.control,
          color = colors.inkPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Icon(
          imageVector = ArchiveIcons.ChevronDown,
          contentDescription = "切换分类",
          tint = colors.inkSecondary,
          modifier = Modifier.size(16.dp),
        )
      }

      DropdownMenu(
        expanded = menuExpanded,
        onDismissRequest = { menuExpanded = false },
        modifier = Modifier.background(colors.surface),
      ) {
        categories.forEach { cat ->
          DropdownMenuItem(
            text = {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                  text = cat,
                  style = ArchiveType.body,
                  color = if (cat == currentCategory) colors.inkPrimary else colors.inkSecondary,
                  modifier = Modifier.weight(1f),
                )
                if (cat == currentCategory) {
                  Spacer(modifier = Modifier.width(12.dp))
                  Box(modifier = Modifier.size(4.dp).background(colors.inkPrimary))
                }
              }
            },
            onClick = {
              menuExpanded = false
              onSelectCategory(cat)
            },
          )
        }
      }
    }

    Spacer(modifier = Modifier.width(ArchiveSpacing.sm))
    Text(
      text = "$bookCount 本",
      style = ArchiveType.tabularCount,
      color = colors.inkSecondary,
    )
    Spacer(modifier = Modifier.width(ArchiveSpacing.xs))

    // 筛选/排序按钮
    Box(
      modifier = Modifier
        .size(36.dp)
        .clip(RoundedCornerShape(8.dp))
        .clickable(role = Role.Button, onClick = onFilterClick),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = ArchiveIcons.Sliders,
        contentDescription = "筛选与排序",
        tint = colors.inkPrimary,
        modifier = Modifier.size(18.dp),
      )
      if (showFilterBadgeDot) {
        Box(
          modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(6.dp)
            .size(5.dp)
            .background(colors.inkPrimary),
        )
      }
    }

    Spacer(modifier = Modifier.width(ArchiveSpacing.xxs))

    // 网格 / 列表切换按钮
    Box(
      modifier = Modifier
        .size(36.dp)
        .clip(RoundedCornerShape(8.dp))
        .clickable(role = Role.Button, onClick = onToggleViewMode),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = if (viewMode == CatalogViewMode.GRID) ArchiveIcons.LayoutGrid else ArchiveIcons.LayoutList,
        contentDescription = "切换视图",
        tint = colors.inkPrimary,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

/**
 * 极简纯单色媒介切换分段条（全部 / 小说 / 漫画）
 */
@Composable
fun MediaFilterStrip(
  selected: MediaFilter,
  onSelect: (MediaFilter) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  Row(
    modifier = modifier
      .clip(RoundedCornerShape(8.dp))
      .background(colors.surfaceSubtle)
      .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
      .padding(3.dp),
    horizontalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    MediaFilter.entries.forEach { filter ->
      val active = filter == selected
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(5.dp))
          .background(if (active) colors.surface else colors.surfaceSubtle)
          .then(
            if (active) Modifier.border(0.6.dp, colors.borderStrong, RoundedCornerShape(5.dp))
            else Modifier,
          )
          .clickable(role = Role.Tab) { onSelect(filter) }
          .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = filter.label,
          style = ArchiveType.caption,
          color = if (active) colors.inkPrimary else colors.inkMuted,
        )
      }
    }
  }
}

/**
 * 下方「02 / Archive index」馆藏 3 列白边书套卡片（与 3D 书盒视觉语言完全一致）
 */
@Composable
fun ArchiveBookGridCard(
  book: BookItem,
  indexNumber: Int,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(ArchiveRadius.card))
      .clickable(role = Role.Button, onClick = onClick),
  ) {
    // 复刻 3D 书套的白纸板装帧封面卡
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(ArchiveRadius.control))
        .background(colors.bookBoardFront)
        .border(0.75.dp, colors.bookEdge, RoundedCornerShape(ArchiveRadius.control))
        .padding(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = String.format("No.%03d", indexNumber),
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
        )
        Text(
          text = book.mediaType.codePrefix,
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
        )
      }
      Spacer(modifier = Modifier.height(4.dp))
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .aspectRatio(2f / 3f)
          .clip(RoundedCornerShape(ArchiveRadius.tag))
          .border(0.5.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.tag)),
      ) {
        BookCoverImage(book = book, modifier = Modifier.fillMaxSize())
      }
      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = book.catalogCode,
        style = ArchiveType.indexMeta,
        color = colors.inkMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Spacer(modifier = Modifier.height(ArchiveSpacing.xs))
    Text(
      text = book.title,
      style = ArchiveType.cardTitle,
      color = colors.inkPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Spacer(modifier = Modifier.height(2.dp))
    Text(
      text = book.author,
      style = ArchiveType.caption,
      color = colors.inkMuted,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/**
 * 下方馆藏列表行（适合搜索结果、图书列表模式、阅读历史）
 */
@Composable
fun ArchiveBookListRow(
  book: BookItem,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  trailing: (@Composable () -> Unit)? = null,
) {
  val colors = ArchiveTheme.colors
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(ArchiveRadius.card))
      .background(colors.surface.copy(alpha = 0.88f))
      .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
      .clickable(role = Role.Button, onClick = onClick)
      .padding(ArchiveSpacing.sm),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier
        .width(56.dp)
        .aspectRatio(2f / 3f)
        .clip(RoundedCornerShape(6.dp))
        .background(colors.bookBoardFront)
        .border(0.6.dp, colors.bookEdge, RoundedCornerShape(6.dp))
        .padding(3.dp),
    ) {
      BookCoverImage(
        book = book,
        modifier = Modifier
          .fillMaxSize()
          .clip(RoundedCornerShape(3.dp)),
      )
    }
    Spacer(modifier = Modifier.width(ArchiveSpacing.sm))
    Column(modifier = Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = book.title,
          style = ArchiveType.cardTitle,
          color = colors.inkPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = book.mediaType.label,
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
          modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(colors.surfaceSubtle)
            .border(0.5.dp, colors.hairline, RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        )
      }
      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = "${book.author} · ${book.status}",
        style = ArchiveType.caption,
        color = colors.inkSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (book.description.isNotBlank()) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = book.description,
          style = ArchiveType.caption,
          color = colors.inkMuted,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(modifier = Modifier.height(6.dp))
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = book.catalogCode,
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
        )
        Text(
          text = "·",
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
        )
        Text(
          text = book.sourceName,
          style = ArchiveType.caption,
          color = colors.inkMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    if (trailing != null) {
      Spacer(modifier = Modifier.width(ArchiveSpacing.xs))
      trailing()
    } else {
      Spacer(modifier = Modifier.width(ArchiveSpacing.xs))
      Icon(
        imageVector = ArchiveIcons.ArrowUpRight,
        contentDescription = null,
        tint = colors.inkMuted,
        modifier = Modifier.size(16.dp),
      )
    }
  }
}

/**
 * 2 列自适应网格容器（供垂直 Scroll 页面内嵌，避免嵌套 LazyVerticalGrid 冲突）
 */
@Composable
fun ArchiveBookGrid(
  books: List<BookItem>,
  onOpenBook: (BookItem) -> Unit,
  columns: Int = 3,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = ArchiveSpacing.pageHorizontal),
    verticalArrangement = Arrangement.spacedBy(ArchiveSpacing.md),
  ) {
    val rows = books.chunked(columns)
    rows.forEachIndexed { rowIdx, rowItems ->
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ArchiveSpacing.sm),
      ) {
        rowItems.forEachIndexed { colIdx, book ->
          ArchiveBookGridCard(
            book = book,
            indexNumber = rowIdx * columns + colIdx + 1,
            onClick = { onOpenBook(book) },
            modifier = Modifier.weight(1f),
          )
        }
        repeat(columns - rowItems.size) {
          Spacer(modifier = Modifier.weight(1f))
        }
      }
    }
  }
}
