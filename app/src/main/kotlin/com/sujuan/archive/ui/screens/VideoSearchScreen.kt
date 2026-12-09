package com.sujuan.archive.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.model.VideoItem
import com.sujuan.archive.ui.components.ArchiveGridBackground
import com.sujuan.archive.ui.components.CircleIconAction
import com.sujuan.archive.ui.components.VideoPosterImage
import com.sujuan.archive.ui.state.VideoSearchUiState
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

/**
 * 影视跨扩展聚合搜索页（支持并发查询全部已启用 Mangayomi JS / 苹果 CMS / M3U / 公版影库 / 本地影片）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoSearchScreen(
  state: VideoSearchUiState,
  enabledSourceCount: Int,
  showGrid: Boolean,
  onQueryChange: (String) -> Unit,
  onSearch: (String?) -> Unit,
  onCancelSearch: () -> Unit,
  onOpenVideo: (VideoItem) -> Unit,
  onOpenSourceManager: () -> Unit,
  onRemoveSearchHistory: (String) -> Unit = {},
  onClearSearchHistory: () -> Unit = {},
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors

  ArchiveGridBackground(showGrid = showGrid, modifier = modifier) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .navigationBarsPadding(),
    ) {
      // 顶部搜索栏
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        CircleIconAction(
          icon = ArchiveIcons.ArrowBack,
          contentDescription = "返回",
          onClick = onBack,
        )
        Row(
          modifier = Modifier
            .weight(1f)
            .height(42.dp)
            .clip(RoundedCornerShape(ArchiveRadius.control))
            .background(colors.surface)
            .border(0.85.dp, colors.borderStrong, RoundedCornerShape(ArchiveRadius.control))
            .padding(horizontal = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(ArchiveIcons.Search, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(8.dp))
          Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (state.query.isEmpty()) {
              Text("搜索动漫、电影或导演", style = ArchiveType.body, color = colors.inkMuted, maxLines = 1)
            }
            BasicTextField(
              value = state.query,
              onValueChange = onQueryChange,
              singleLine = true,
              textStyle = ArchiveType.body.copy(color = colors.inkPrimary),
              cursorBrush = SolidColor(colors.inkPrimary),
              keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
              keyboardActions = KeyboardActions(onSearch = { onSearch(null) }),
              modifier = Modifier.fillMaxWidth(),
            )
          }
          if (state.query.isNotEmpty()) {
            Icon(
              imageVector = ArchiveIcons.Close,
              contentDescription = "清空",
              tint = colors.inkMuted,
              modifier = Modifier
                .size(16.dp)
                .clickable { onQueryChange("") },
            )
          }
        }
        Box(
          modifier = Modifier
            .height(42.dp)
            .clip(RoundedCornerShape(ArchiveRadius.control))
            .background(if (state.isSearching) colors.surfaceRaised else colors.primaryButtonBg)
            .clickable { if (state.isSearching) onCancelSearch() else onSearch(null) }
            .padding(horizontal = 14.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = if (state.isSearching) "停止" else "搜索",
            style = ArchiveType.control,
            color = if (state.isSearching) colors.inkPrimary else colors.primaryButtonFg,
          )
        }
      }

      // 进度与源数量行
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = state.statusHint.ifBlank { "输入片名跨扩展并发检索" },
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = "$enabledSourceCount 源启用 ›",
          style = ArchiveType.indexMeta,
          color = colors.inkSecondary,
          modifier = Modifier.clickable(onClick = onOpenSourceManager),
        )
      }

      if (state.isSearching && state.totalSources > 0) {
        val ratio = (state.completedSources.toFloat() / state.totalSources.coerceAtLeast(1)).coerceIn(0.06f, 1f)
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp)
            .height(2.dp)
            .background(colors.hairline),
        ) {
          Box(
            modifier = Modifier
              .fillMaxWidth(ratio)
              .fillMaxHeight()
              .background(colors.inkPrimary),
          )
        }
      }

      // 持久化历史搜索记录（支持单条删除与一键清空）
      if ((state.results.isEmpty() || state.query.isBlank()) && !state.isSearching) {
        Spacer(modifier = Modifier.height(ArchiveSpacing.md))
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "搜索历史",
            style = ArchiveType.sectionTitle,
            color = colors.inkPrimary,
          )
          if (state.recentQueries.isNotEmpty()) {
            Text(
              text = "清空历史",
              style = ArchiveType.indexMeta,
              color = colors.inkMuted,
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onClearSearchHistory)
                .padding(horizontal = 6.dp, vertical = 4.dp),
            )
          }
        }
        Spacer(modifier = Modifier.height(10.dp))
        if (state.recentQueries.isEmpty()) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal)
              .clip(RoundedCornerShape(ArchiveRadius.card))
              .background(colors.surface.copy(alpha = 0.72f))
              .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
              .padding(horizontal = ArchiveSpacing.md, vertical = 14.dp),
          ) {
            Text(
              text = "暂无影视搜索历史，输入片名、动漫或导演开始全站检索",
              style = ArchiveType.caption,
              color = colors.inkMuted,
            )
          }
        } else {
          FlowRow(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            state.recentQueries.forEach { word ->
              Row(
                modifier = Modifier
                  .clip(RoundedCornerShape(10.dp))
                  .background(colors.surface)
                  .border(0.75.dp, colors.hairline, RoundedCornerShape(10.dp))
                  .clickable { onSearch(word) }
                  .padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Text(word, style = ArchiveType.caption, color = colors.inkPrimary)
                Icon(
                  imageVector = ArchiveIcons.Close,
                  contentDescription = "删除历史词",
                  tint = colors.inkMuted,
                  modifier = Modifier
                    .size(13.dp)
                    .clickable { onRemoveSearchHistory(word) },
                )
              }
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(ArchiveSpacing.xs))

      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
          horizontal = ArchiveSpacing.pageHorizontal,
          vertical = ArchiveSpacing.sm,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        itemsIndexed(
          items = state.results,
          key = { i, item -> "$i:${item.sourceId}:${item.link}" },
        ) { _, item ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(ArchiveRadius.card))
              .background(colors.surface)
              .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
              .clickable { onOpenVideo(item) }
              .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Box(
              modifier = Modifier
                .width(56.dp)
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(5.dp))
                .border(0.5.dp, colors.hairline, RoundedCornerShape(5.dp)),
            ) {
              VideoPosterImage(item = item, modifier = Modifier.fillMaxSize())
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = item.title,
                style = ArchiveType.cardTitle,
                fontWeight = FontWeight.Medium,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                text = listOf(item.sourceName, item.lang, item.year, item.status)
                  .filter { it.isNotBlank() }
                  .joinToString(" · "),
                style = ArchiveType.indexMeta,
                color = colors.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              if (item.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                  text = item.description,
                  style = ArchiveType.caption,
                  color = colors.inkSecondary,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
            Spacer(modifier = Modifier.width(6.dp))
            Icon(ArchiveIcons.ArrowUpRight, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(16.dp))
          }
        }
      }
    }
  }
}
