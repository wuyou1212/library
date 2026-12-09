package com.sujuan.archive.ui.screens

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.model.VideoEpisode
import com.sujuan.archive.data.model.VideoItem
import com.sujuan.archive.ui.components.ArchiveGridBackground
import com.sujuan.archive.ui.components.CircleIconAction
import com.sujuan.archive.ui.components.VideoPosterImage
import com.sujuan.archive.ui.components.formatVideoDuration
import com.sujuan.archive.ui.state.VideoDetailUiState
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

/**
 * 影片 / 番剧详情页：
 * - 硬壳 2:3 胶片档案盒海报 + 片名/导演/年份/状态/来源/类型标签
 * - 多线路分组切换（适配苹果 CMS `$$$` 与 Mangayomi `scanlator`）+ 正序/倒序
 * - 根据集名长度自动切换「紧凑 3 列选集格」或「序号清单」
 * - 底部 1 主（继续播放 / 立即放映）+ 1 次（加入追番）操作栏
 */
@Composable
fun VideoDetailScreen(
  state: VideoDetailUiState,
  showGrid: Boolean,
  onBack: () -> Unit,
  onToggleWatchlist: (VideoItem) -> Unit,
  onSelectGroup: (String) -> Unit,
  onToggleOrder: () -> Unit,
  onPlayEpisode: (VideoItem, List<VideoEpisode>, Int) -> Unit,
  onRetry: (VideoItem) -> Unit,
  onSearchAlternatives: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  val item = state.item ?: return

  val groups = remember(state.episodes) {
    state.episodes.map { it.group }.distinct()
  }
  val activeGroup = state.selectedGroup.takeIf { it in groups } ?: groups.firstOrNull().orEmpty()
  val groupEpisodes = remember(state.episodes, activeGroup) {
    if (groups.size <= 1) state.episodes else state.episodes.filter { it.group == activeGroup }
  }
  val displayEpisodes = remember(groupEpisodes, state.reverseOrder) {
    if (state.reverseOrder) groupEpisodes.asReversed() else groupEpisodes
  }
  val useCompactGrid = remember(groupEpisodes) {
    groupEpisodes.size >= 4 && groupEpisodes.all { it.name.length <= 12 }
  }

  ArchiveGridBackground(showGrid = showGrid, modifier = modifier) {
    Box(modifier = Modifier.fillMaxSize()) {
      LazyColumn(
        modifier = Modifier
          .fillMaxSize()
          .statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 104.dp),
      ) {
        item(key = "topbar") {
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
              text = item.catalogCode,
              style = ArchiveType.indexMeta,
              color = colors.inkMuted,
            )
            CircleIconAction(
              icon = ArchiveIcons.Search,
              contentDescription = "搜索同名片源",
              onClick = { onSearchAlternatives(item.title) },
            )
          }
        }

        // 海报盒 + 影片元数据
        item(key = "hero_meta") {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
            verticalAlignment = Alignment.Top,
          ) {
            Column(
              modifier = Modifier
                .width(120.dp)
                .clip(RoundedCornerShape(ArchiveRadius.control))
                .background(colors.bookBoardFront)
                .border(0.85.dp, colors.bookEdge, RoundedCornerShape(ArchiveRadius.control))
                .padding(7.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text("VD", style = ArchiveType.indexMeta, color = colors.inkMuted)
                Text(if (item.isLocal) "LOC" else item.lang.take(4), style = ArchiveType.indexMeta, color = colors.inkMuted)
              }
              Spacer(modifier = Modifier.height(5.dp))
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .aspectRatio(2f / 3f)
                  .clip(RoundedCornerShape(4.dp))
                  .border(0.5.dp, colors.hairline, RoundedCornerShape(4.dp)),
              ) {
                VideoPosterImage(item = item, modifier = Modifier.fillMaxSize())
              }
              Spacer(modifier = Modifier.height(5.dp))
              Text(item.catalogCode, style = ArchiveType.indexMeta, color = colors.inkMuted, maxLines = 1)
            }

            Spacer(modifier = Modifier.width(ArchiveSpacing.md))

            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = item.title,
                style = ArchiveType.sectionTitle,
                color = colors.inkPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
              )
              if (item.director.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                  text = item.director,
                  style = ArchiveType.caption,
                  color = colors.inkSecondary,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Spacer(modifier = Modifier.height(6.dp))
              val meta = item.metaSummary().ifBlank { "影视档案" }
              Text(text = meta, style = ArchiveType.caption, color = colors.inkMuted)
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text = "来源：${item.sourceName}",
                style = ArchiveType.indexMeta,
                color = colors.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              if (item.lastWatchedAt > 0L && item.lastPositionMs > 1_000L) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                  text = "上次看到：${item.lastEpisodeTitle.ifBlank { "第 ${item.lastEpisodeIndex + 1} 集" }} · ${formatVideoDuration(item.lastPositionMs)}",
                  style = ArchiveType.indexMeta,
                  color = colors.inkPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              if (item.genres.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                  modifier = Modifier.horizontalScroll(rememberScrollState()),
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  item.genres.take(4).forEach { g ->
                    Text(
                      text = g,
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
        if (item.description.isNotBlank()) {
          item(key = "synopsis") {
            Spacer(modifier = Modifier.height(ArchiveSpacing.lg))
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ArchiveSpacing.pageHorizontal),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text("简介", style = ArchiveType.sectionTitle, color = colors.inkPrimary)
              Spacer(modifier = Modifier.width(8.dp))
              Box(modifier = Modifier.weight(1f).height(0.6.dp).background(colors.hairline))
            }
            Spacer(modifier = Modifier.height(ArchiveSpacing.xs))
            Text(
              text = item.description,
              style = ArchiveType.body,
              color = colors.inkSecondary,
              modifier = Modifier.padding(horizontal = ArchiveSpacing.pageHorizontal),
            )
          }
        }

        // 分集标题行 + 多线路 tabs
        item(key = "ep_header") {
          Spacer(modifier = Modifier.height(ArchiveSpacing.xl))
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Text("选集", style = ArchiveType.sectionTitle, color = colors.inkPrimary)
              Text(
                text = "${groupEpisodes.size} 集",
                style = ArchiveType.tabularCount,
                color = colors.inkMuted,
              )
            }
            if (groupEpisodes.size > 1) {
              Row(
                modifier = Modifier
                  .clip(RoundedCornerShape(6.dp))
                  .background(colors.surface)
                  .border(0.75.dp, colors.hairline, RoundedCornerShape(6.dp))
                  .clickable(onClick = onToggleOrder)
                  .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(ArchiveIcons.SwapOrder, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(13.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(if (state.reverseOrder) "倒序" else "正序", style = ArchiveType.caption, color = colors.inkPrimary)
              }
            }
          }
          if (groups.size > 1) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = ArchiveSpacing.pageHorizontal),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              groups.forEach { g ->
                val sel = g == activeGroup
                Box(
                  modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (sel) colors.primaryButtonBg else colors.surface)
                    .border(0.75.dp, if (sel) colors.primaryButtonBg else colors.hairline, RoundedCornerShape(6.dp))
                    .clickable { onSelectGroup(g) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                  Text(
                    text = g,
                    style = ArchiveType.indexMeta,
                    color = if (sel) colors.primaryButtonFg else colors.inkSecondary,
                  )
                }
              }
            }
          }
          Spacer(modifier = Modifier.height(ArchiveSpacing.sm))
        }

        when {
          state.isLoading -> {
            item(key = "ep_loading") {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 40.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                CircularProgressIndicator(color = colors.inkPrimary, strokeWidth = 1.6.dp, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Text("正在解析剧集列表…", style = ArchiveType.caption, color = colors.inkMuted)
              }
            }
          }
          state.error != null || displayEpisodes.isEmpty() -> {
            item(key = "ep_error") {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = ArchiveSpacing.pageHorizontal)
                  .clip(RoundedCornerShape(ArchiveRadius.card))
                  .background(colors.surface)
                  .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
                  .padding(ArchiveSpacing.md),
              ) {
                Text(
                  text = state.error ?: "当前扩展未返回剧集列表",
                  style = ArchiveType.cardTitle,
                  color = if (state.error != null) colors.statusError else colors.inkPrimary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                  text = "可能是网络受限、扩展站点改版或需要代理。可以重试或全网检索同名片源。",
                  style = ArchiveType.caption,
                  color = colors.inkSecondary,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(8.dp))
                      .background(colors.primaryButtonBg)
                      .clickable { onSearchAlternatives(item.title) }
                      .padding(horizontal = 14.dp, vertical = 8.dp),
                  ) {
                    Text("全网搜同名", style = ArchiveType.caption, color = colors.primaryButtonFg)
                  }
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(8.dp))
                      .background(colors.surfaceSubtle)
                      .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
                      .clickable { onRetry(item) }
                      .padding(horizontal = 12.dp, vertical = 8.dp),
                  ) {
                    Text("重试", style = ArchiveType.caption, color = colors.inkPrimary)
                  }
                }
              }
            }
          }
          useCompactGrid -> {
            val chunked = displayEpisodes.chunked(3)
            items(
              items = chunked,
              key = { row -> row.joinToString("|") { "${it.index}:${it.url}" } },
            ) { row ->
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                row.forEach { ep ->
                  val globalIdx = groupEpisodes.indexOfFirst { it.index == ep.index && it.url == ep.url }.coerceAtLeast(0)
                  val isCurrent = item.lastWatchedAt > 0L && item.lastEpisodeIndex == globalIdx
                  Box(
                    modifier = Modifier
                      .weight(1f)
                      .height(44.dp)
                      .clip(RoundedCornerShape(8.dp))
                      .background(if (isCurrent) colors.primaryButtonBg else colors.surface)
                      .border(0.75.dp, if (isCurrent) colors.primaryButtonBg else colors.hairline, RoundedCornerShape(8.dp))
                      .clickable { onPlayEpisode(item, groupEpisodes, globalIdx) }
                      .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                  ) {
                    Text(
                      text = ep.name,
                      style = ArchiveType.caption,
                      fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                      color = if (isCurrent) colors.primaryButtonFg else colors.inkPrimary,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }
                repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
              }
            }
          }
          else -> {
            itemsIndexed(
              items = displayEpisodes,
              key = { i, ep -> "$i:${ep.index}:${ep.url}" },
            ) { _, ep ->
              val globalIdx = groupEpisodes.indexOfFirst { it.index == ep.index && it.url == ep.url }.coerceAtLeast(0)
              val isCurrent = item.lastWatchedAt > 0L && item.lastEpisodeIndex == globalIdx
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable { onPlayEpisode(item, groupEpisodes, globalIdx) }
                  .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = String.format("%02d", globalIdx + 1),
                  style = ArchiveType.indexMeta,
                  color = if (isCurrent) colors.inkPrimary else colors.inkMuted,
                  modifier = Modifier.width(32.dp),
                )
                Text(
                  text = ep.name,
                  style = ArchiveType.body,
                  fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                  color = if (isCurrent) colors.inkPrimary else colors.inkSecondary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                  imageVector = ArchiveIcons.Play,
                  contentDescription = "播放",
                  tint = if (isCurrent) colors.inkPrimary else colors.inkMuted,
                  modifier = Modifier.size(14.dp),
                )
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

      // 底部操作栏（1 次 + 1 主）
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
            .clickable { onToggleWatchlist(item) },
          horizontalArrangement = Arrangement.Center,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = if (item.inWatchlist) ArchiveIcons.Check else ArchiveIcons.Bookmark,
            contentDescription = null,
            tint = colors.inkPrimary,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = if (item.inWatchlist) "已追番" else "加入追番",
            style = ArchiveType.control,
            color = colors.inkPrimary,
          )
        }
        Row(
          modifier = Modifier
            .weight(1.35f)
            .height(46.dp)
            .clip(RoundedCornerShape(ArchiveRadius.control))
            .background(colors.primaryButtonBg)
            .clickable {
              if (groupEpisodes.isNotEmpty()) {
                val target = if (item.lastWatchedAt > 0L) item.lastEpisodeIndex.coerceIn(0, groupEpisodes.lastIndex) else 0
                onPlayEpisode(item, groupEpisodes, target)
              } else if (!state.isLoading) {
                onSearchAlternatives(item.title)
              }
            },
          horizontalArrangement = Arrangement.Center,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (groupEpisodes.isNotEmpty()) {
            Icon(ArchiveIcons.Play, contentDescription = null, tint = colors.primaryButtonFg, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(6.dp))
          }
          val label = when {
            state.isLoading -> "加载分集中…"
            groupEpisodes.isEmpty() -> "全网搜同名"
            item.lastWatchedAt > 0L -> "继续放映 · 第 ${item.lastEpisodeIndex.coerceIn(0, groupEpisodes.lastIndex) + 1} 集"
            else -> "立即放映"
          }
          Text(text = label, style = ArchiveType.control, color = colors.primaryButtonFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}
