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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.model.BookItem
import com.sujuan.archive.ui.components.ArchiveGridBackground
import com.sujuan.archive.ui.components.BookCoverImage
import com.sujuan.archive.ui.components.CircleIconAction
import com.sujuan.archive.ui.state.ExploreFeedUiState
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

/**
 * 书源广场 · 独立分类榜单列表页（复刻参考视频点击分类标签如「玄幻」后的富信息书单流，融入档案纸视觉）。
 * - 支持滚动到底部自动加载下一页
 * - 支持一键「置入 3D 书架」将该分类直接送回发现页立体展架陈列
 * - 遇到登录 / 人机验证时提供「去登录 / 验证」按钮打开可见 WebView 窗口
 */
@Composable
fun ExploreCategoryBooksScreen(
  state: ExploreFeedUiState,
  showGrid: Boolean,
  onOpenBook: (BookItem) -> Unit,
  onLoadMore: () -> Unit,
  onRefresh: () -> Unit,
  onSendTo3DShelf: () -> Unit,
  onOpenVerify: (url: String, sourceName: String, reason: String?) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  val listState = rememberLazyListState()

  val shouldLoadMore by remember(state.books.size, state.isLoading, state.hasMore) {
    derivedStateOf {
      val total = listState.layoutInfo.totalItemsCount
      val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
      state.books.isNotEmpty() && !state.isLoading && state.hasMore && lastVisible >= total - 3
    }
  }

  LaunchedEffect(shouldLoadMore) {
    if (shouldLoadMore) onLoadMore()
  }

  val sourceName = state.source?.bookSourceName.orEmpty()
  val categoryTitle = state.category?.title ?: "分类榜单"

  ArchiveGridBackground(showGrid = showGrid, modifier = modifier) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .navigationBarsPadding(),
    ) {
      // 顶部导航栏（← 玄幻 + 书源名 + 置入 3D 书架 + 刷新）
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
            text = categoryTitle,
            style = ArchiveType.sectionTitle,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = buildString {
              append(sourceName)
              if (state.books.isNotEmpty()) append(" · ${state.books.size} 部 · 第 ${state.page} 页")
            },
            style = ArchiveType.indexMeta,
            color = colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (state.books.isNotEmpty()) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(8.dp))
              .background(colors.surface)
              .border(0.75.dp, colors.borderStrong, RoundedCornerShape(8.dp))
              .clickable(role = Role.Button, onClick = onSendTo3DShelf)
              .padding(horizontal = 10.dp, vertical = 7.dp),
          ) {
            Text("置入展架", style = ArchiveType.caption, color = colors.inkPrimary)
          }
          Spacer(modifier = Modifier.width(6.dp))
        }
        CircleIconAction(
          icon = ArchiveIcons.Refresh,
          contentDescription = "刷新",
          onClick = onRefresh,
        )
      }

      if (state.isLoading && state.books.isEmpty()) {
        LinearProgressIndicator(
          color = colors.inkPrimary,
          trackColor = colors.hairline,
          modifier = Modifier
            .fillMaxWidth()
            .height(2.dp),
        )
      } else {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(0.75.dp)
            .background(colors.hairline),
        )
      }

      when {
        state.isLoading && state.books.isEmpty() -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              CircularProgressIndicator(
                color = colors.inkPrimary,
                strokeWidth = 1.6.dp,
                modifier = Modifier.size(22.dp),
              )
              Spacer(modifier = Modifier.height(10.dp))
              Text(
                text = "正在加载「$categoryTitle」…",
                style = ArchiveType.caption,
                color = colors.inkMuted,
              )
            }
          }
        }
        state.error != null && state.books.isEmpty() -> {
          Box(
            modifier = Modifier
              .fillMaxSize()
              .padding(ArchiveSpacing.xl),
            contentAlignment = Alignment.Center,
          ) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(ArchiveRadius.card))
                .background(colors.surface.copy(alpha = 0.94f))
                .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
                .padding(ArchiveSpacing.lg),
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              Text(
                text = state.error,
                style = ArchiveType.cardTitle,
                color = if (state.verificationUrl != null) colors.inkPrimary else colors.statusError,
              )
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text = if (state.verificationUrl != null) {
                  "该站点需要手动登录或完成安全验证，验证完成后会自动同步 Cookie 并重新加载。"
                } else {
                  "可重试拉取，或在内置网页窗口打开站点检查是否需要登录/验证。"
                },
                style = ArchiveType.caption,
                color = colors.inkSecondary,
              )
              Spacer(modifier = Modifier.height(14.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val verifyTarget = state.verificationUrl
                  ?: state.source?.loginUrl?.takeIf { it.startsWith("http") }
                  ?: state.source?.bookSourceUrl?.takeIf { it.startsWith("http") }
                if (verifyTarget != null && state.source?.isBuiltinApi != true) {
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(8.dp))
                      .background(colors.primaryButtonBg)
                      .clickable {
                        onOpenVerify(verifyTarget, sourceName, state.error)
                      }
                      .padding(horizontal = 14.dp, vertical = 8.dp),
                  ) {
                    Text(
                      text = if (state.verificationUrl != null) "去登录 / 验证" else "网页验证",
                      style = ArchiveType.caption,
                      color = colors.primaryButtonFg,
                    )
                  }
                }
                Box(
                  modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceSubtle)
                    .border(0.75.dp, colors.borderStrong, RoundedCornerShape(8.dp))
                    .clickable(onClick = onRefresh)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                  Text("重试", style = ArchiveType.caption, color = colors.inkPrimary)
                }
              }
            }
          }
        }
        else -> {
          LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = ArchiveSpacing.sm),
          ) {
            itemsIndexed(
              items = state.books,
              key = { i, b -> "$i:${b.id}:${b.bookUrl}" },
            ) { index, book ->
              ExploreFeedBookRow(
                book = book,
                onClick = { onOpenBook(book) },
              )
              if (index < state.books.lastIndex) {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ArchiveSpacing.pageHorizontal)
                    .height(0.6.dp)
                    .background(colors.hairline),
                )
              }
            }

            item(key = "footer") {
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 20.dp),
                contentAlignment = Alignment.Center,
              ) {
                when {
                  state.isLoading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                      color = colors.inkPrimary,
                      strokeWidth = 1.5.dp,
                      modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("正在加载第 ${state.page + 1} 页…", style = ArchiveType.caption, color = colors.inkMuted)
                  }
                  state.hasMore -> Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(8.dp))
                      .background(colors.surface)
                      .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
                      .clickable(onClick = onLoadMore)
                      .padding(horizontal = 18.dp, vertical = 8.dp),
                  ) {
                    Text("加载下一页", style = ArchiveType.caption, color = colors.inkSecondary)
                  }
                  else -> Text("— 已加载全部 —", style = ArchiveType.indexMeta, color = colors.inkMuted)
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ExploreFeedBookRow(
  book: BookItem,
  onClick: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(role = Role.Button, onClick = onClick)
      .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 12.dp),
    verticalAlignment = Alignment.Top,
  ) {
    // 2:3 书盒装帧缩略封面
    Box(
      modifier = Modifier
        .width(74.dp)
        .aspectRatio(2f / 2.85f)
        .clip(RoundedCornerShape(6.dp))
        .background(colors.bookBoardFront)
        .border(0.75.dp, colors.bookEdge, RoundedCornerShape(6.dp)),
    ) {
      BookCoverImage(book = book, modifier = Modifier.fillMaxSize())
    }

    Spacer(modifier = Modifier.width(14.dp))

    Column(modifier = Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (book.inShelf) {
          Box(
            modifier = Modifier
              .size(6.dp)
              .clip(CircleShape)
              .background(colors.statusOk),
          )
          Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
          text = book.title,
          style = ArchiveType.featuredBookTitle,
          color = colors.inkPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
      }
      Spacer(modifier = Modifier.height(4.dp))
      val authorStatus = buildString {
        append("作者：")
        append(book.author.ifBlank { "佚名" })
        if (book.status.isNotBlank() && book.status != "连载中") {
          append(" · ")
          append(book.status)
        }
        if (book.wordCount.isNotBlank()) {
          append(" · ")
          append(book.wordCount)
        }
      }
      Text(
        text = authorStatus,
        style = ArchiveType.caption,
        color = colors.inkSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (book.latestChapter.isNotBlank()) {
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = "最新：${book.latestChapter}",
          style = ArchiveType.caption,
          color = colors.inkMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (book.description.isNotBlank()) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "简介：${book.description}",
          style = ArchiveType.caption,
          color = colors.inkMuted,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}
