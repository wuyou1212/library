package com.sujuan.archive.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.data.model.VideoItem
import com.sujuan.archive.ui.components.ArchiveGridBackground
import com.sujuan.archive.ui.components.BookCoverImage
import com.sujuan.archive.ui.components.CircleIconAction
import com.sujuan.archive.ui.components.VideoPosterImage
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

private enum class BrowseHistoryFilter(val label: String) {
  ALL("全部"),
  BOOKS("阅读历史"),
  VIDEOS("观影历史"),
}

private sealed interface HistoryEntry {
  val sortTime: Long
  val key: String

  data class BookEntry(val book: BookItem) : HistoryEntry {
    override val sortTime: Long = book.lastReadAt
    override val key: String = "book:${book.id}"
  }

  data class VideoEntry(val video: VideoItem) : HistoryEntry {
    override val sortTime: Long = video.lastWatchedAt
    override val key: String = "video:${video.id}"
  }
}

/**
 * 设置 → 历史浏览独立页：聚合管理阅读历史与观影历史，支持点击续看、单条移除与分类清空。
 */
@Composable
fun BrowseHistoryScreen(
  bookHistory: List<BookItem>,
  videoHistory: List<VideoItem>,
  showGrid: Boolean,
  onOpenBook: (BookItem) -> Unit,
  onOpenVideo: (VideoItem) -> Unit,
  onRemoveBook: (String) -> Unit,
  onRemoveVideo: (String) -> Unit,
  onClearBooks: () -> Unit,
  onClearVideos: () -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  var filter by remember { mutableStateOf(BrowseHistoryFilter.ALL) }
  var confirmClear by remember { mutableStateOf(false) }

  val entries = remember(bookHistory, videoHistory, filter) {
    when (filter) {
      BrowseHistoryFilter.ALL -> {
        (bookHistory.map { HistoryEntry.BookEntry(it) } + videoHistory.map { HistoryEntry.VideoEntry(it) })
          .sortedByDescending { it.sortTime }
      }
      BrowseHistoryFilter.BOOKS -> bookHistory.sortedByDescending { it.lastReadAt }.map { HistoryEntry.BookEntry(it) }
      BrowseHistoryFilter.VIDEOS -> videoHistory.sortedByDescending { it.lastWatchedAt }.map { HistoryEntry.VideoEntry(it) }
    }
  }

  ArchiveGridBackground(showGrid = showGrid, modifier = modifier) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .navigationBarsPadding(),
    ) {
      // 顶栏
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CircleIconAction(
          icon = ArchiveIcons.ArrowBack,
          contentDescription = "返回",
          onClick = onBack,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "历史浏览",
            style = ArchiveType.sectionTitle,
            color = colors.inkPrimary,
          )
          Text(
            text = "阅读 ${bookHistory.size} · 观影 ${videoHistory.size}",
            style = ArchiveType.indexMeta,
            color = colors.inkMuted,
          )
        }
        if (entries.isNotEmpty()) {
          Text(
            text = "清空",
            style = ArchiveType.caption,
            color = colors.statusError,
            modifier = Modifier
              .clip(RoundedCornerShape(8.dp))
              .background(colors.statusError.copy(alpha = 0.08f))
              .clickable { confirmClear = true }
              .padding(horizontal = 12.dp, vertical = 6.dp),
          )
        }
      }

      // 分段切换：全部 / 阅读历史 / 观影历史
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp)
          .clip(RoundedCornerShape(ArchiveRadius.control))
          .background(colors.surfaceSubtle)
          .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.control))
          .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        BrowseHistoryFilter.entries.forEach { tab ->
          val active = tab == filter
          val count = when (tab) {
            BrowseHistoryFilter.ALL -> bookHistory.size + videoHistory.size
            BrowseHistoryFilter.BOOKS -> bookHistory.size
            BrowseHistoryFilter.VIDEOS -> videoHistory.size
          }
          Box(
            modifier = Modifier
              .weight(1f)
              .clip(RoundedCornerShape(7.dp))
              .background(if (active) colors.surface else colors.surfaceSubtle)
              .then(
                if (active) Modifier.border(0.65.dp, colors.borderStrong, RoundedCornerShape(7.dp))
                else Modifier,
              )
              .clickable { filter = tab }
              .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = if (count > 0) "${tab.label} ($count)" else tab.label,
              style = ArchiveType.caption,
              fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
              color = if (active) colors.inkPrimary else colors.inkMuted,
              maxLines = 1,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(6.dp))

      if (entries.isEmpty()) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal)
              .clip(RoundedCornerShape(ArchiveRadius.card))
              .background(colors.surface)
              .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
              .padding(horizontal = 24.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Text(
              text = "暂无浏览记录",
              style = ArchiveType.cardTitle,
              color = colors.inkPrimary,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = "你在文库浏览过的小说漫画，或在放映室看过的影片，都会自动留存在这里方便随时续看。",
              style = ArchiveType.caption,
              color = colors.inkMuted,
            )
          }
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(
            horizontal = ArchiveSpacing.pageHorizontal,
            vertical = ArchiveSpacing.sm,
          ),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          items(items = entries, key = { it.key }) { entry ->
            when (entry) {
              is HistoryEntry.BookEntry -> BookHistoryCard(
                book = entry.book,
                onClick = { onOpenBook(entry.book) },
                onRemove = { onRemoveBook(entry.book.id) },
              )
              is HistoryEntry.VideoEntry -> VideoHistoryCard(
                video = entry.video,
                onClick = { onOpenVideo(entry.video) },
                onRemove = { onRemoveVideo(entry.video.id) },
              )
            }
          }
        }
      }
    }
  }

  if (confirmClear) {
    val label = when (filter) {
      BrowseHistoryFilter.ALL -> "全部阅读与观影历史"
      BrowseHistoryFilter.BOOKS -> "全部阅读历史"
      BrowseHistoryFilter.VIDEOS -> "全部观影历史"
    }
    AlertDialog(
      onDismissRequest = { confirmClear = false },
      containerColor = colors.surface,
      title = { Text("清空历史浏览", style = ArchiveType.featuredBookTitle, color = colors.inkPrimary) },
      text = { Text("确定要清空${label}吗？不会影响已加入书架或追番的作品。", style = ArchiveType.body, color = colors.inkSecondary) },
      confirmButton = {
        TextButton(onClick = {
          confirmClear = false
          when (filter) {
            BrowseHistoryFilter.ALL -> {
              onClearBooks()
              onClearVideos()
            }
            BrowseHistoryFilter.BOOKS -> onClearBooks()
            BrowseHistoryFilter.VIDEOS -> onClearVideos()
          }
        }) {
          Text("确认清空", color = colors.statusError)
        }
      },
      dismissButton = {
        TextButton(onClick = { confirmClear = false }) {
          Text("取消", color = colors.inkMuted)
        }
      },
    )
  }
}

@Composable
private fun BookHistoryCard(
  book: BookItem,
  onClick: () -> Unit,
  onRemove: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  val pct = if (book.totalChapters > 0) {
    (((book.lastReadChapterIndex + 1).toFloat() / book.totalChapters) * 100f).coerceIn(0f, 100f)
  } else 0f

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(ArchiveRadius.card))
      .background(colors.surface)
      .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
      .clickable(onClick = onClick)
      .padding(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier
        .width(50.dp)
        .aspectRatio(2f / 3f)
        .clip(RoundedCornerShape(8.dp))
        .background(colors.surfaceSubtle)
        .border(0.6.dp, colors.hairline, RoundedCornerShape(8.dp)),
    ) {
      BookCoverImage(book = book, modifier = Modifier.fillMaxSize())
    }
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = book.title,
          style = ArchiveType.cardTitle,
          fontWeight = FontWeight.SemiBold,
          color = colors.inkPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        Text(
          text = book.mediaType.label,
          style = ArchiveType.indexMeta,
          color = colors.inkSecondary,
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(colors.surfaceSubtle)
            .border(0.5.dp, colors.hairline, RoundedCornerShape(5.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        )
      }
      Spacer(modifier = Modifier.height(4.dp))
      val chapterHint = book.lastReadChapterTitle.ifBlank {
        if (book.totalChapters > 0) "共 ${book.totalChapters} 章" else "已浏览详情"
      }
      Text(
        text = chapterHint,
        style = ArchiveType.caption,
        color = colors.inkSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(modifier = Modifier.height(4.dp))
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = listOf(book.sourceName, formatRelativeTime(book.lastReadAt))
            .filter { it.isNotBlank() }
            .joinToString(" · "),
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        if (pct > 0f) {
          Text(
            text = "${pct.toInt()}%",
            style = ArchiveType.tabularCount,
            color = colors.inkSecondary,
          )
        }
      }
      if (pct > 0f) {
        Spacer(modifier = Modifier.height(5.dp))
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(2.5.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(colors.hairline),
        ) {
          Box(
            modifier = Modifier
              .fillMaxWidth((pct / 100f).coerceIn(0.03f, 1f))
              .fillMaxHeight()
              .clip(RoundedCornerShape(999.dp))
              .background(colors.inkPrimary),
          )
        }
      }
    }
    Spacer(modifier = Modifier.width(6.dp))
    Box(
      modifier = Modifier
        .size(30.dp)
        .clip(RoundedCornerShape(8.dp))
        .clickable(onClick = onRemove),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = ArchiveIcons.Close,
        contentDescription = "移除此记录",
        tint = colors.inkMuted,
        modifier = Modifier.size(15.dp),
      )
    }
  }
}

@Composable
private fun VideoHistoryCard(
  video: VideoItem,
  onClick: () -> Unit,
  onRemove: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  val fraction = video.progressFraction

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(ArchiveRadius.card))
      .background(colors.surface)
      .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
      .clickable(onClick = onClick)
      .padding(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier
        .width(50.dp)
        .aspectRatio(2f / 3f)
        .clip(RoundedCornerShape(8.dp))
        .background(colors.surfaceSubtle)
        .border(0.6.dp, colors.hairline, RoundedCornerShape(8.dp)),
    ) {
      VideoPosterImage(item = video, modifier = Modifier.fillMaxSize())
    }
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = video.title,
          style = ArchiveType.cardTitle,
          fontWeight = FontWeight.SemiBold,
          color = colors.inkPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        Text(
          text = "影视",
          style = ArchiveType.indexMeta,
          color = colors.inkSecondary,
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(colors.surfaceSubtle)
            .border(0.5.dp, colors.hairline, RoundedCornerShape(5.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        )
      }
      Spacer(modifier = Modifier.height(4.dp))
      val epHint = when {
        video.lastEpisodeTitle.isNotBlank() -> "上次看到：${video.lastEpisodeTitle}"
        video.qualityHint.isNotBlank() -> video.qualityHint
        else -> "已浏览影片详情"
      }
      Text(
        text = epHint,
        style = ArchiveType.caption,
        color = colors.inkSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(modifier = Modifier.height(4.dp))
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = listOf(video.sourceName, formatRelativeTime(video.lastWatchedAt))
            .filter { it.isNotBlank() }
            .joinToString(" · "),
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        if (fraction > 0f) {
          Text(
            text = "${(fraction * 100).toInt()}%",
            style = ArchiveType.tabularCount,
            color = colors.inkSecondary,
          )
        }
      }
      if (fraction > 0f) {
        Spacer(modifier = Modifier.height(5.dp))
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(2.5.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(colors.hairline),
        ) {
          Box(
            modifier = Modifier
              .fillMaxWidth(fraction.coerceIn(0.03f, 1f))
              .fillMaxHeight()
              .clip(RoundedCornerShape(999.dp))
              .background(colors.inkPrimary),
          )
        }
      }
    }
    Spacer(modifier = Modifier.width(6.dp))
    Box(
      modifier = Modifier
        .size(30.dp)
        .clip(RoundedCornerShape(8.dp))
        .clickable(onClick = onRemove),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = ArchiveIcons.Close,
        contentDescription = "移除此记录",
        tint = colors.inkMuted,
        modifier = Modifier.size(15.dp),
      )
    }
  }
}

private fun formatRelativeTime(timestampMs: Long): String {
  if (timestampMs <= 0L) return ""
  val diff = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
  val min = diff / 60_000L
  return when {
    min < 1 -> "刚刚"
    min < 60 -> "${min}分钟前"
    min < 1440 -> "${min / 60}小时前"
    min < 10_080 -> "${min / 1440}天前"
    else -> "较早"
  }
}
