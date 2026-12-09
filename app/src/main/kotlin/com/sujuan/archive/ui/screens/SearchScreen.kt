package com.sujuan.archive.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.model.AggregatedSearchBook
import com.sujuan.archive.data.model.MediaFilter
import com.sujuan.archive.data.model.SearchMatchMode
import com.sujuan.archive.data.model.SearchSortMode
import com.sujuan.archive.ui.components.ArchiveBookListRow
import com.sujuan.archive.ui.components.ArchiveGridBackground
import com.sujuan.archive.ui.components.ArchiveSectionHeader
import com.sujuan.archive.ui.components.CircleIconAction
import com.sujuan.archive.ui.components.MediaFilterStrip
import com.sujuan.archive.ui.state.SearchUiState
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

/**
 * 全网多源聚合搜索页（v2）：
 * - 默认开启「智能相关」相关性评分排序，自动屏蔽书源返回的无关热门榜脏数据
 * - 默认开启「聚合同名」，将多源同名书合并为一张卡片并展示可用源数量（点入详情自带候选换源列表）
 * - 提供丰富且克制的搜索选项：匹配模式（智能相关/精确书名/仅搜作者/全部原始）、排序（相关度/多源优先/书源权重）、书源分组、仅看有封面
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
  state: SearchUiState,
  enabledSourceCount: Int,
  availableGroups: List<String>,
  showGrid: Boolean,
  onQueryChange: (String) -> Unit,
  onSearch: (String?) -> Unit,
  onCancelSearch: () -> Unit,
  onSelectMediaFilter: (MediaFilter) -> Unit,
  onSelectMatchMode: (SearchMatchMode) -> Unit,
  onSelectSortMode: (SearchSortMode) -> Unit,
  onToggleAggregate: () -> Unit,
  onToggleOnlyWithCover: () -> Unit,
  onSelectSourceGroup: (String) -> Unit,
  onOpenAggregatedBook: (AggregatedSearchBook) -> Unit,
  onOpenSourceManager: () -> Unit,
  onRemoveSearchHistory: (String) -> Unit = {},
  onClearSearchHistory: () -> Unit = {},
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  var showOptions by remember { mutableStateOf(false) }
  var groupMenuExpanded by remember { mutableStateOf(false) }

  val hasCustomOptions = state.matchMode != SearchMatchMode.SMART ||
    state.sortMode != SearchSortMode.RELEVANCE ||
    !state.aggregateSameTitle ||
    state.onlyWithCover ||
    state.selectedSourceGroup != "全部分组"

  ArchiveGridBackground(showGrid = showGrid, modifier = modifier) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding(),
    ) {
      // 顶部搜索输入行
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
        Spacer(modifier = Modifier.width(ArchiveSpacing.xs))
        Row(
          modifier = Modifier
            .weight(1f)
            .height(42.dp)
            .clip(RoundedCornerShape(ArchiveRadius.control))
            .background(colors.surface)
            .border(0.85.dp, colors.borderStrong, RoundedCornerShape(ArchiveRadius.control))
            .padding(horizontal = ArchiveSpacing.sm),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = ArchiveIcons.Search,
            contentDescription = null,
            tint = colors.inkMuted,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(ArchiveSpacing.xs))
          Box(modifier = Modifier.weight(1f)) {
            if (state.query.isEmpty()) {
              Text(
                text = "搜索书名或作者",
                style = ArchiveType.body,
                color = colors.inkMuted,
              )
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
            Box(
              modifier = Modifier
                .size(28.dp)
                .clickable { onQueryChange("") },
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = ArchiveIcons.Close,
                contentDescription = "清空",
                tint = colors.inkMuted,
                modifier = Modifier.size(15.dp),
              )
            }
          }
        }
        Spacer(modifier = Modifier.width(ArchiveSpacing.xs))
        Box(
          modifier = Modifier
            .height(42.dp)
            .clip(RoundedCornerShape(ArchiveRadius.control))
            .background(if (state.isSearching) colors.surfaceRaised else colors.primaryButtonBg)
            .clickable {
              if (state.isSearching) onCancelSearch() else onSearch(null)
            }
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

      // 第一行筛选：媒介 + 高级选项开关 + 书源数
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.xxs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        MediaFilterStrip(selected = state.mediaFilter, onSelect = onSelectMediaFilter)
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(6.dp))
              .background(if (showOptions) colors.primaryButtonBg else colors.surfaceSubtle)
              .border(0.6.dp, colors.hairline, RoundedCornerShape(6.dp))
              .clickable { showOptions = !showOptions }
              .padding(horizontal = 8.dp, vertical = 5.dp),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = ArchiveIcons.Sliders,
                contentDescription = "搜索选项",
                tint = if (showOptions) colors.primaryButtonFg else colors.inkPrimary,
                modifier = Modifier.size(13.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text(
                text = "选项",
                style = ArchiveType.indexMeta,
                color = if (showOptions) colors.primaryButtonFg else colors.inkPrimary,
              )
              if (hasCustomOptions && !showOptions) {
                Spacer(modifier = Modifier.width(4.dp))
                Box(modifier = Modifier.size(4.dp).background(colors.inkPrimary))
              }
            }
          }
          Row(
            modifier = Modifier
              .clip(RoundedCornerShape(6.dp))
              .clickable(onClick = onOpenSourceManager)
              .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = ArchiveIcons.GlobeSource,
              contentDescription = null,
              tint = colors.inkSecondary,
              modifier = Modifier.size(13.dp),
            )
            Spacer(modifier = Modifier.width(3.dp))
            Text(
              text = "${enabledSourceCount}源",
              style = ArchiveType.indexMeta,
              color = colors.inkSecondary,
            )
          }
        }
      }

      // 快捷匹配模式横滑胶囊（常用选项无需展开即可一点切换）
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        SearchMatchMode.entries.forEach { mode ->
          SearchOptionChip(
            label = mode.label,
            active = state.matchMode == mode,
            onClick = { onSelectMatchMode(mode) },
          )
        }
        Box(modifier = Modifier.width(1.dp).height(14.dp).background(colors.hairline))
        SearchOptionChip(
          label = if (state.aggregateSameTitle) "聚合同名 ✓" else "聚合同名",
          active = state.aggregateSameTitle,
          onClick = onToggleAggregate,
        )
      }

      // 展开的高级搜索选项（排序 / 书源分组 / 仅看有封面）
      AnimatedVisibility(visible = showOptions) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp)
            .clip(RoundedCornerShape(ArchiveRadius.control))
            .background(colors.surface.copy(alpha = 0.94f))
            .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.control))
            .padding(ArchiveSpacing.sm),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text("排序", style = ArchiveType.caption, color = colors.inkMuted, modifier = Modifier.width(36.dp))
            SearchSortMode.entries.forEach { sm ->
              SearchOptionChip(
                label = sm.label,
                active = state.sortMode == sm,
                onClick = { onSelectSortMode(sm) },
              )
            }
          }
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text("范围", style = ArchiveType.caption, color = colors.inkMuted, modifier = Modifier.width(36.dp))
            Box {
              Row(
                modifier = Modifier
                  .clip(RoundedCornerShape(6.dp))
                  .background(colors.surfaceSubtle)
                  .border(0.6.dp, colors.hairline, RoundedCornerShape(6.dp))
                  .clickable { groupMenuExpanded = true }
                  .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(state.selectedSourceGroup, style = ArchiveType.caption, color = colors.inkPrimary)
                Spacer(modifier = Modifier.width(4.dp))
                Icon(ArchiveIcons.ChevronDown, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(13.dp))
              }
              DropdownMenu(
                expanded = groupMenuExpanded,
                onDismissRequest = { groupMenuExpanded = false },
                modifier = Modifier.background(colors.surface),
              ) {
                availableGroups.forEach { grp ->
                  DropdownMenuItem(
                    text = { Text(grp, style = ArchiveType.caption, color = colors.inkPrimary) },
                    onClick = {
                      groupMenuExpanded = false
                      onSelectSourceGroup(grp)
                    },
                  )
                }
              }
            }
            SearchOptionChip(
              label = if (state.onlyWithCover) "仅看有封面 ✓" else "仅看有封面",
              active = state.onlyWithCover,
              onClick = onToggleOnlyWithCover,
            )
          }
        }
      }

      // 极细并发检索进度条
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

      if (state.statusHint.isNotBlank()) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = state.statusHint,
            style = ArchiveType.indexMeta,
            color = colors.inkMuted,
            modifier = Modifier.weight(1f),
          )
          if (state.filteredOutNoiseCount > 0 && state.matchMode != SearchMatchMode.RAW_ALL) {
            Text(
              text = "查看原始",
              style = ArchiveType.indexMeta,
              color = colors.inkSecondary,
              modifier = Modifier
                .clickable { onSelectMatchMode(SearchMatchMode.RAW_ALL) }
                .padding(start = 8.dp),
            )
          }
        }
      }

      if ((state.aggregatedResults.isEmpty() || state.query.isBlank()) && !state.isSearching) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = ArchiveSpacing.md),
        ) {
          if (state.rawTotalCount > 0 && state.query.isNotBlank() && state.matchMode != SearchMatchMode.RAW_ALL) {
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
                text = "已自动屏蔽 ${state.rawTotalCount} 条与「${state.query}」无关的书源推荐榜内容",
                style = ArchiveType.cardTitle,
                color = colors.inkPrimary,
              )
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text = "若作品存在别名/外文名，可切换「智能相关」或「全部原始」，或更换关键词重试。",
                style = ArchiveType.caption,
                color = colors.inkSecondary,
              )
              Spacer(modifier = Modifier.height(10.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.matchMode != SearchMatchMode.SMART) {
                  SearchOptionChip("切到智能相关", true) { onSelectMatchMode(SearchMatchMode.SMART) }
                }
                SearchOptionChip("查看全部原始", false) { onSelectMatchMode(SearchMatchMode.RAW_ALL) }
              }
            }
            Spacer(modifier = Modifier.height(ArchiveSpacing.lg))
          }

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
          Spacer(modifier = Modifier.height(ArchiveSpacing.sm))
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
                text = "暂无搜索历史，输入书名或作者开始全网检索",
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
              state.recentQueries.forEach { term ->
                Row(
                  modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surface)
                    .border(0.75.dp, colors.hairline, RoundedCornerShape(10.dp))
                    .clickable { onSearch(term) }
                    .padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(text = term, style = ArchiveType.caption, color = colors.inkPrimary)
                  Icon(
                    imageVector = ArchiveIcons.Close,
                    contentDescription = "删除历史词",
                    tint = colors.inkMuted,
                    modifier = Modifier
                      .size(13.dp)
                      .clickable { onRemoveSearchHistory(term) },
                  )
                }
              }
            }
          }

          Spacer(modifier = Modifier.height(ArchiveSpacing.xl))
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal)
              .clip(RoundedCornerShape(ArchiveRadius.card))
              .background(colors.surface.copy(alpha = 0.86f))
              .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
              .padding(ArchiveSpacing.md),
          ) {
            Text(text = "搜索优化提示", style = ArchiveType.cardTitle, color = colors.inkPrimary)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = "若启用了上百个社区书源，建议先在「书源管理」执行一次「一键校验」并停用失效/空目录源，搜索速度与可读率会大幅提升。",
              style = ArchiveType.caption,
              color = colors.inkSecondary,
            )
            Spacer(modifier = Modifier.height(ArchiveSpacing.sm))
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(colors.primaryButtonBg)
                .clickable(onClick = onOpenSourceManager)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
              Text(
                text = "前往书源管理与校验",
                style = ArchiveType.caption,
                color = colors.primaryButtonFg,
              )
            }
          }
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(
            horizontal = ArchiveSpacing.pageHorizontal,
            vertical = ArchiveSpacing.sm,
          ),
          verticalArrangement = Arrangement.spacedBy(ArchiveSpacing.sm),
        ) {
          // 使用 index + groupKey 保证绝对唯一，彻底避免重复 key 引发 Compose 闪退
          itemsIndexed(
            items = state.aggregatedResults,
            key = { index, item -> "$index:${item.groupKey}" },
          ) { _, agg ->
            val displayBook = if (agg.sourceCount > 1) {
              agg.primary.copy(
                sourceName = "${agg.primary.sourceName} 等 ${agg.sourceCount} 源",
              )
            } else agg.primary

            ArchiveBookListRow(
              book = displayBook,
              onClick = { onOpenAggregatedBook(agg) },
              trailing = {
                Column(horizontalAlignment = Alignment.End) {
                  if (agg.sourceCount > 1) {
                    Text(
                      text = "${agg.sourceCount} 源",
                      style = ArchiveType.indexMeta,
                      color = colors.inkPrimary,
                      modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.surfaceRaised)
                        .border(0.6.dp, colors.borderStrong, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                  }
                  Icon(
                    imageVector = ArchiveIcons.ArrowUpRight,
                    contentDescription = null,
                    tint = colors.inkMuted,
                    modifier = Modifier.size(16.dp),
                  )
                }
              },
            )
          }
          item { Spacer(modifier = Modifier.height(32.dp)) }
        }
      }
    }
  }
}

@Composable
private fun SearchOptionChip(
  label: String,
  active: Boolean,
  onClick: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(6.dp))
      .background(if (active) colors.primaryButtonBg else colors.surface)
      .border(0.65.dp, if (active) colors.primaryButtonBg else colors.hairline, RoundedCornerShape(6.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 5.dp),
  ) {
    Text(
      text = label,
      style = ArchiveType.caption,
      color = if (active) colors.primaryButtonFg else colors.inkSecondary,
    )
  }
}
