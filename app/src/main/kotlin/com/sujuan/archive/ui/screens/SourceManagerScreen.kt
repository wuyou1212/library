package com.sujuan.archive.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.sujuan.archive.ui.state.SourceManagerMemoryState
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.model.LegadoBookSource
import com.sujuan.archive.data.model.MediaFilter
import com.sujuan.archive.data.model.MediaType
import com.sujuan.archive.data.model.SourceCheckResult
import com.sujuan.archive.data.model.SourceHealthState
import com.sujuan.archive.data.model.SourceSubscription
import com.sujuan.archive.ui.components.ArchiveGridBackground
import com.sujuan.archive.ui.components.ArchiveSectionHeader
import com.sujuan.archive.ui.components.CircleIconAction
import com.sujuan.archive.ui.components.MediaFilterStrip
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

private enum class HealthFilter(val label: String) {
  ALL("全部状态"),
  VERIFIED("可读"),
  NEEDS_AUTH("需验证"),
  FAILED("失效"),
  ENABLED("已启用"),
  DISABLED("已停用"),
}

/**
 * 书源管理与主流精品书源订阅中心（v3）：
 * - 点击任意书源或「编辑」打开 Legado 风格六标签可视化编辑器 + 分步调试器；长按或点「多选」进入批量管理模式
 * - 完整批量操作：全选 / 反选 / 选中失效 / 选中已停用 / 批量启用 / 批量停用 / 批量校验 / 删除所有所选
 * - 6 态筛选：全部状态 / 可读 / 需验证 / 失效 / 已启用 / 已停用
 * - 修复「删除失效」计数与实际删除不一致的问题（支持清理任意失效源，内置源可在「我的」随时一键恢复）
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SourceManagerScreen(
  sources: List<LegadoBookSource>,
  subscriptions: List<SourceSubscription>,
  checkResults: Map<String, SourceCheckResult>,
  isCheckingAll: Boolean,
  checkProgress: Pair<Int, Int>,
  importingSubId: String?,
  isImportingUrl: Boolean,
  initialTab: Int = 0,
  memory: SourceManagerMemoryState = SourceManagerMemoryState(),
  onUpdateMemory: ((SourceManagerMemoryState) -> SourceManagerMemoryState) -> Unit = {},
  showGrid: Boolean = true,
  onCreateSource: () -> Unit,
  onEditSource: (LegadoBookSource) -> Unit,
  onVerifySource: (LegadoBookSource) -> Unit = {},
  onToggleSource: (String) -> Unit,
  onBatchSetEnabled: (Set<String>, Boolean) -> Unit,
  onDisableBadSources: () -> Unit,
  onDeleteSource: (String) -> Unit,
  onDeleteSourcesBatch: (Set<String>) -> Unit = {},
  onDeleteFailedSources: () -> Unit,
  onCheckAllSources: (List<LegadoBookSource>?) -> Unit,
  onCheckSingleSource: (LegadoBookSource) -> Unit,
  onImportUrl: (String) -> Unit,
  onImportJsonText: (String) -> Unit,
  onImportLocalFile: () -> Unit,
  onImportSubscription: (SourceSubscription) -> Unit,
  onShowToast: (String) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  val context = LocalContext.current
  @Suppress("DEPRECATION")
  val clipboard = LocalClipboardManager.current

  var activeTab by remember {
    mutableIntStateOf(if (initialTab != 0) initialTab.coerceIn(0, 1) else memory.activeTab.coerceIn(0, 1))
  }
  var filterQuery by remember { mutableStateOf(memory.filterQuery) }
  var mediaFilter by remember { mutableStateOf(memory.mediaFilter) }
  var healthFilter by remember {
    mutableStateOf(
      HealthFilter.entries.firstOrNull { it.name == memory.healthFilterName } ?: HealthFilter.ALL,
    )
  }
  var selectedGroup by remember { mutableStateOf(memory.selectedGroup) }
  var groupMenuExpanded by remember { mutableStateOf(false) }

  val listState = rememberLazyListState(
    initialFirstVisibleItemIndex = memory.scrollIndex.coerceAtLeast(0),
    initialFirstVisibleItemScrollOffset = memory.scrollOffset.coerceAtLeast(0),
  )

  // 实时记忆当前筛选条件与滚动位置：点进网页/编辑再退出来时 100% 回到原位置，绝不跳回原始页
  LaunchedEffect(activeTab, filterQuery, mediaFilter, healthFilter, selectedGroup) {
    onUpdateMemory {
      it.copy(
        activeTab = activeTab,
        filterQuery = filterQuery,
        mediaFilter = mediaFilter,
        healthFilterName = healthFilter.name,
        selectedGroup = selectedGroup,
      )
    }
  }
  LaunchedEffect(listState) {
    snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
      .distinctUntilChanged()
      .collect { (idx, off) ->
        onUpdateMemory { it.copy(scrollIndex = idx, scrollOffset = off) }
      }
  }

  // 多选批量管理状态
  var selectionMode by remember { mutableStateOf(false) }
  var selectedUrls by remember { mutableStateOf<Set<String>>(emptySet()) }
  var confirmBatchDelete by remember { mutableStateOf(false) }

  var showUrlDialog by remember { mutableStateOf(false) }
  var urlInput by remember { mutableStateOf("") }

  var showPasteDialog by remember { mutableStateOf(false) }
  var jsonInput by remember { mutableStateOf("") }

  var moreImportMenu by remember { mutableStateOf(false) }

  val allGroups = remember(sources) {
    listOf("全部分组") + sources.flatMap { it.groupsList.ifEmpty { listOf(it.displayGroup) } }
      .distinct()
      .sorted()
      .take(40)
  }

  val installedUrlSet = remember(sources) { sources.map { it.bookSourceUrl }.toSet() }

  val filteredSources = remember(sources, filterQuery, mediaFilter, healthFilter, selectedGroup, checkResults) {
    val q = filterQuery.trim()
    sources.filter { src ->
      val typeOk = when (mediaFilter) {
        MediaFilter.ALL -> true
        MediaFilter.NOVEL -> src.mediaType == MediaType.NOVEL
        MediaFilter.COMIC -> src.mediaType == MediaType.COMIC
      }
      val grpOk = selectedGroup == "全部分组" ||
        src.groupsList.any { it.equals(selectedGroup, true) } ||
        src.displayGroup == selectedGroup
      val st = checkResults[src.bookSourceUrl]
      val healthOk = when (healthFilter) {
        HealthFilter.ALL -> true
        HealthFilter.VERIFIED -> st?.verifiedToc == true || st?.state == SourceHealthState.OK || st?.state == SourceHealthState.SLOW
        HealthFilter.NEEDS_AUTH -> st?.state == SourceHealthState.NEEDS_AUTH
        HealthFilter.FAILED -> st?.state == SourceHealthState.FAILED
        HealthFilter.ENABLED -> src.enabled
        HealthFilter.DISABLED -> !src.enabled
      }
      val qOk = q.isEmpty() ||
        src.bookSourceName.contains(q, true) ||
        src.displayGroup.contains(q, true) ||
        src.bookSourceUrl.contains(q, true)
      typeOk && grpOk && healthOk && qOk
    }
  }

  // 严格按当前已装书源统计各状态数量（彻底消除“按钮显示3、点击清理0”的计数错位）
  val failedCount = remember(sources, checkResults) {
    sources.count { checkResults[it.bookSourceUrl]?.state == SourceHealthState.FAILED }
  }
  val needsAuthCount = remember(sources, checkResults) {
    sources.count { checkResults[it.bookSourceUrl]?.state == SourceHealthState.NEEDS_AUTH }
  }
  val disabledCount = remember(sources) { sources.count { !it.enabled } }
  val verifiedCount = remember(sources, checkResults) {
    sources.count {
      checkResults[it.bookSourceUrl]?.let { r ->
        r.verifiedToc || r.state == SourceHealthState.OK || r.state == SourceHealthState.SLOW
      } == true
    }
  }
  val validSelectedUrls = remember(selectedUrls, installedUrlSet) {
    selectedUrls.intersect(installedUrlSet)
  }

  ArchiveGridBackground(showGrid = showGrid, modifier = modifier) {
    Box(modifier = Modifier.fillMaxSize()) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .statusBarsPadding(),
      ) {
        // 顶栏（普通态 / 多选批量管理态自动切换）
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          CircleIconAction(
            icon = if (selectionMode) ArchiveIcons.Close else ArchiveIcons.ArrowBack,
            contentDescription = if (selectionMode) "退出多选" else "返回",
            onClick = {
              if (selectionMode) {
                selectionMode = false
                selectedUrls = emptySet()
              } else onBack()
            },
          )
          Spacer(modifier = Modifier.width(ArchiveSpacing.sm))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = if (selectionMode) "已选 ${validSelectedUrls.size} 项" else "书源管理",
              style = ArchiveType.sectionTitle,
              color = colors.inkPrimary,
            )
            val meta = if (selectionMode) {
              "当前 ${filteredSources.size} 项 · 点卡片勾选"
            } else {
              buildString {
                append("${sources.count { it.enabled }}/${sources.size} 启用")
                if (disabledCount > 0) append(" · $disabledCount 停用")
                else if (verifiedCount > 0) append(" · $verifiedCount 可读")
              }
            }
            Text(text = meta, style = ArchiveType.indexMeta, color = colors.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }

          if (selectionMode) {
            val allFilteredUrls = filteredSources.map { it.bookSourceUrl }.toSet()
            val allSelected = allFilteredUrls.isNotEmpty() && allFilteredUrls.all { it in validSelectedUrls }
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceRaised)
                .border(0.7.dp, colors.hairline, RoundedCornerShape(8.dp))
                .clickable {
                  selectedUrls = if (allSelected) validSelectedUrls - allFilteredUrls else validSelectedUrls + allFilteredUrls
                }
                .padding(horizontal = 9.dp, vertical = 7.dp),
            ) {
              Text(if (allSelected) "取消全选" else "全选", style = ArchiveType.caption, color = colors.inkPrimary)
            }
            Spacer(modifier = Modifier.width(5.dp))
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceRaised)
                .border(0.7.dp, colors.hairline, RoundedCornerShape(8.dp))
                .clickable {
                  selectedUrls = allFilteredUrls - validSelectedUrls
                }
                .padding(horizontal = 9.dp, vertical = 7.dp),
            ) {
              Text("反选", style = ArchiveType.caption, color = colors.inkPrimary)
            }
          } else {
            if (activeTab == 0 && sources.isNotEmpty()) {
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .background(colors.surfaceRaised)
                  .border(0.7.dp, colors.hairline, RoundedCornerShape(8.dp))
                  .clickable {
                    selectionMode = true
                    selectedUrls = emptySet()
                  }
                  .padding(horizontal = 9.dp, vertical = 7.dp),
              ) {
                Text("多选", style = ArchiveType.caption, color = colors.inkPrimary)
              }
              Spacer(modifier = Modifier.width(4.dp))
            }
            CircleIconAction(
              icon = ArchiveIcons.Plus,
              contentDescription = "新建书源",
              onClick = onCreateSource,
            )
            Spacer(modifier = Modifier.width(4.dp))
            CircleIconAction(
              icon = ArchiveIcons.Link,
              contentDescription = "网络 URL 导入",
              onClick = { showUrlDialog = true },
            )
            Spacer(modifier = Modifier.width(4.dp))
            Box {
              CircleIconAction(
                icon = ArchiveIcons.MoreVert,
                contentDescription = "更多导入与批量操作",
                onClick = { moreImportMenu = true },
              )
              DropdownMenu(
                expanded = moreImportMenu,
                onDismissRequest = { moreImportMenu = false },
                modifier = Modifier.background(colors.surface),
              ) {
                DropdownMenuItem(
                  text = { Text("本地 .json 文件导入", style = ArchiveType.body, color = colors.inkPrimary) },
                  onClick = { moreImportMenu = false; onImportLocalFile() },
                )
                DropdownMenuItem(
                  text = { Text("粘贴 JSON 文本导入", style = ArchiveType.body, color = colors.inkPrimary) },
                  onClick = { moreImportMenu = false; showPasteDialog = true },
                )
                DropdownMenuItem(
                  text = { Text("进入多选批量管理", style = ArchiveType.body, color = colors.inkPrimary) },
                  onClick = {
                    moreImportMenu = false
                    activeTab = 0
                    selectionMode = true
                  },
                )
                DropdownMenuItem(
                  text = { Text("启用当前筛选 (${filteredSources.size})", style = ArchiveType.body, color = colors.inkPrimary) },
                  onClick = {
                    moreImportMenu = false
                    onBatchSetEnabled(filteredSources.map { it.bookSourceUrl }.toSet(), true)
                  },
                )
                DropdownMenuItem(
                  text = { Text("停用当前筛选 (${filteredSources.size})", style = ArchiveType.body, color = colors.inkPrimary) },
                  onClick = {
                    moreImportMenu = false
                    onBatchSetEnabled(filteredSources.map { it.bookSourceUrl }.toSet(), false)
                  },
                )
                DropdownMenuItem(
                  text = { Text("停用失效与空目录源", style = ArchiveType.body, color = colors.inkPrimary) },
                  onClick = { moreImportMenu = false; onDisableBadSources() },
                )
                if (disabledCount > 0) {
                  DropdownMenuItem(
                    text = { Text("删除全部已停用源 ($disabledCount)", style = ArchiveType.body, color = colors.statusError) },
                    onClick = {
                      moreImportMenu = false
                      selectedUrls = sources.filter { !it.enabled }.map { it.bookSourceUrl }.toSet()
                      selectionMode = true
                      confirmBatchDelete = true
                    },
                  )
                }
                if (failedCount > 0) {
                  DropdownMenuItem(
                    text = { Text("删除全部失效源 ($failedCount)", style = ArchiveType.body, color = colors.statusError) },
                    onClick = { moreImportMenu = false; onDeleteFailedSources() },
                  )
                }
              }
            }
          }
        }

      // 双分段切换：已装书源 / 主流精品源库
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.xxs)
          .clip(RoundedCornerShape(ArchiveRadius.control))
          .background(colors.surfaceSubtle)
          .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.control))
          .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        listOf(
          "已装书源 (${sources.size})",
          "主流精品源库 (${subscriptions.size})",
        ).forEachIndexed { idx, label ->
          val active = activeTab == idx
          Box(
            modifier = Modifier
              .weight(1f)
              .clip(RoundedCornerShape(6.dp))
              .background(if (active) colors.surface else colors.surfaceSubtle)
              .then(
                if (active) Modifier.border(0.6.dp, colors.borderStrong, RoundedCornerShape(6.dp))
                else Modifier,
              )
              .clickable { activeTab = idx }
              .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = label,
              style = ArchiveType.caption,
              color = if (active) colors.inkPrimary else colors.inkMuted,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(ArchiveSpacing.sm))

      if (activeTab == 0) {
        // 搜索 + 深度校验按钮
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(ArchiveSpacing.xs),
        ) {
          Row(
            modifier = Modifier
              .weight(1f)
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
              if (filterQuery.isEmpty()) {
                Text("筛选书源名称 / 分组 / 域名", style = ArchiveType.caption, color = colors.inkMuted)
              }
              BasicTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                singleLine = true,
                textStyle = ArchiveType.caption.copy(color = colors.inkPrimary),
                cursorBrush = SolidColor(colors.inkPrimary),
                modifier = Modifier.fillMaxWidth(),
              )
            }
          }
          Box(
            modifier = Modifier
              .height(36.dp)
              .clip(RoundedCornerShape(8.dp))
              .background(if (isCheckingAll) colors.surfaceRaised else colors.primaryButtonBg)
              .clickable {
                val scopeTargets = filteredSources.filter { it.enabled }.ifEmpty { filteredSources }
                onCheckAllSources(scopeTargets)
              }
              .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = if (isCheckingAll) "停止 ${checkProgress.first}/${checkProgress.second}" else "深度校验",
              style = ArchiveType.caption,
              color = if (isCheckingAll) colors.inkPrimary else colors.primaryButtonFg,
            )
          }
        }

        if (isCheckingAll && checkProgress.second > 0) {
          val ratio = (checkProgress.first.toFloat() / checkProgress.second).coerceIn(0.04f, 1f)
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 6.dp)
              .height(2.dp)
              .background(colors.hairline),
          ) {
            Box(modifier = Modifier.fillMaxWidth(ratio).fillMaxHeight().background(colors.inkPrimary))
          }
        } else {
          Spacer(modifier = Modifier.height(ArchiveSpacing.xs))
        }

        // 媒介 + 分组下拉 + 状态筛选横滑条
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = ArchiveSpacing.pageHorizontal),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          MediaFilterStrip(selected = mediaFilter, onSelect = { mediaFilter = it })
          Box {
            Row(
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surface)
                .border(0.65.dp, colors.hairline, RoundedCornerShape(6.dp))
                .clickable { groupMenuExpanded = true }
                .padding(horizontal = 9.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(selectedGroup, style = ArchiveType.caption, color = colors.inkPrimary)
              Spacer(modifier = Modifier.width(3.dp))
              Icon(ArchiveIcons.ChevronDown, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(12.dp))
            }
            DropdownMenu(
              expanded = groupMenuExpanded,
              onDismissRequest = { groupMenuExpanded = false },
              modifier = Modifier.background(colors.surface),
            ) {
              allGroups.forEach { grp ->
                DropdownMenuItem(
                  text = { Text(grp, style = ArchiveType.caption, color = colors.inkPrimary) },
                  onClick = { groupMenuExpanded = false; selectedGroup = grp },
                )
              }
            }
          }
          HealthFilter.entries.forEach { hf ->
            val active = hf == healthFilter
            val countTag = when (hf) {
              HealthFilter.DISABLED -> if (disabledCount > 0) " $disabledCount" else ""
              HealthFilter.FAILED -> if (failedCount > 0) " $failedCount" else ""
              HealthFilter.NEEDS_AUTH -> if (needsAuthCount > 0) " $needsAuthCount" else ""
              HealthFilter.VERIFIED -> if (verifiedCount > 0) " $verifiedCount" else ""
              else -> ""
            }
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(if (active) colors.primaryButtonBg else colors.surface)
                .border(0.65.dp, colors.hairline, RoundedCornerShape(6.dp))
                .clickable { healthFilter = hf }
                .padding(horizontal = 9.dp, vertical = 6.dp),
            ) {
              Text("${hf.label}$countTag", style = ArchiveType.caption, color = if (active) colors.primaryButtonFg else colors.inkSecondary)
            }
          }
        }

        // 快捷操作行（多选模式提供一键选失效/选已停用；普通模式提供停用不可读 & 删除失效）
        if (selectionMode) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState())
              .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (failedCount > 0) {
              Text(
                text = "选中失效 ($failedCount)",
                style = ArchiveType.indexMeta,
                color = colors.statusError,
                modifier = Modifier
                  .clip(RoundedCornerShape(6.dp))
                  .background(colors.surface)
                  .border(0.65.dp, colors.hairline, RoundedCornerShape(6.dp))
                  .clickable {
                    selectedUrls = sources.filter { checkResults[it.bookSourceUrl]?.state == SourceHealthState.FAILED }
                      .map { it.bookSourceUrl }.toSet()
                  }
                  .padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }
            if (disabledCount > 0) {
              Text(
                text = "选中已停用 ($disabledCount)",
                style = ArchiveType.indexMeta,
                color = colors.inkPrimary,
                modifier = Modifier
                  .clip(RoundedCornerShape(6.dp))
                  .background(colors.surface)
                  .border(0.65.dp, colors.hairline, RoundedCornerShape(6.dp))
                  .clickable {
                    selectedUrls = sources.filter { !it.enabled }.map { it.bookSourceUrl }.toSet()
                  }
                  .padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }
            Text(
              text = "清空选择",
              style = ArchiveType.indexMeta,
              color = colors.inkMuted,
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surface)
                .border(0.65.dp, colors.hairline, RoundedCornerShape(6.dp))
                .clickable { selectedUrls = emptySet() }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            )
          }
        } else if (failedCount > 0 || disabledCount > 0) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (failedCount > 0) {
              Text(
                text = "停用不可读",
                style = ArchiveType.indexMeta,
                color = colors.inkSecondary,
                modifier = Modifier.clickable(onClick = onDisableBadSources).padding(horizontal = 8.dp, vertical = 2.dp),
              )
              Text(
                text = "删除失效 ($failedCount)",
                style = ArchiveType.indexMeta,
                color = colors.statusError,
                modifier = Modifier.clickable(onClick = onDeleteFailedSources).padding(horizontal = 8.dp, vertical = 2.dp),
              )
            }
          }
        } else {
          Spacer(modifier = Modifier.height(4.dp))
        }

        LazyColumn(
          state = listState,
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(
            start = ArchiveSpacing.pageHorizontal,
            end = ArchiveSpacing.pageHorizontal,
            top = ArchiveSpacing.xs,
            bottom = if (selectionMode) 96.dp else 36.dp,
          ),
          verticalArrangement = Arrangement.spacedBy(ArchiveSpacing.xs),
        ) {
          itemsIndexed(filteredSources, key = { i, src -> "$i:${src.bookSourceUrl}" }) { _, src ->
            val checked = src.bookSourceUrl in validSelectedUrls
            InstalledSourceRow(
              source = src,
              checkResult = checkResults[src.bookSourceUrl],
              selectionMode = selectionMode,
              isSelected = checked,
              onSelectToggle = {
                selectedUrls = if (checked) validSelectedUrls - src.bookSourceUrl else validSelectedUrls + src.bookSourceUrl
              },
              onEnterSelection = {
                selectionMode = true
                selectedUrls = validSelectedUrls + src.bookSourceUrl
              },
              onToggle = { onToggleSource(src.bookSourceUrl) },
              onCheck = { onCheckSingleSource(src) },
              onVerify = { onVerifySource(src) },
              onEdit = { onEditSource(src) },
              onDelete = { onDeleteSource(src.bookSourceUrl) },
            )
          }
          item { Spacer(modifier = Modifier.height(16.dp)) }
        }
      } else {
        // Tab 1: 主流精品书源在线订阅库
        val grouped = remember(subscriptions) { subscriptions.groupBy { it.category } }
        LazyColumn(
          state = listState,
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(vertical = ArchiveSpacing.xs),
          verticalArrangement = Arrangement.spacedBy(ArchiveSpacing.sm),
        ) {
          item {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ArchiveSpacing.pageHorizontal)
                .clip(RoundedCornerShape(ArchiveRadius.card))
                .background(colors.surface.copy(alpha = 0.9f))
                .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
                .padding(ArchiveSpacing.sm),
            ) {
              Text(
                text = "以下为开源社区高频维护的 Legado 标准书源/漫画源直链，点击「一键导入」自动拉取并按 URL 去重（主链不通自动切换 jsDelivr 镜像）。导入大合集后建议切回「已装书源」执行一次「深度校验」并停用失效源。",
                style = ArchiveType.caption,
                color = colors.inkSecondary,
              )
            }
          }

          grouped.forEach { (category, itemsInGroup) ->
            item {
              Spacer(modifier = Modifier.height(ArchiveSpacing.xs))
              ArchiveSectionHeader(
                indexLabel = "Repository / $category",
                title = category,
              )
            }
            itemsIndexed(itemsInGroup, key = { i, sub -> "$i:${sub.id}" }) { _, sub ->
              SubscriptionCard(
                subscription = sub,
                isImporting = importingSubId == sub.id,
                onImport = { onImportSubscription(sub) },
                onCopyUrl = {
                  clipboard.setText(AnnotatedString(sub.url))
                  onShowToast("已复制链接：${sub.name}")
                },
                onOpenBrowser = {
                  runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sub.homepageUrl ?: sub.url)))
                  }.onFailure { onShowToast("未找到可用浏览器") }
                },
                modifier = Modifier.padding(horizontal = ArchiveSpacing.pageHorizontal),
              )
            }
          }
          item { Spacer(modifier = Modifier.height(36.dp)) }
        }
      }
      }

      // 底部悬浮多选批量操作栏
      AnimatedVisibility(
        visible = selectionMode && activeTab == 0,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
          .navigationBarsPadding()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 12.dp),
      ) {
        val count = validSelectedUrls.size
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface.copy(alpha = 0.96f))
            .border(0.9.dp, colors.borderStrong, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          BatchBarButton(
            label = "启用",
            enabled = count > 0,
            onClick = {
              onBatchSetEnabled(validSelectedUrls, true)
              selectionMode = false
              selectedUrls = emptySet()
            },
            modifier = Modifier.weight(1f),
          )
          BatchBarButton(
            label = "停用",
            enabled = count > 0,
            onClick = {
              onBatchSetEnabled(validSelectedUrls, false)
              selectionMode = false
              selectedUrls = emptySet()
            },
            modifier = Modifier.weight(1f),
          )
          BatchBarButton(
            label = "校验",
            enabled = count > 0,
            onClick = {
              val targets = sources.filter { it.bookSourceUrl in validSelectedUrls }
              selectionMode = false
              selectedUrls = emptySet()
              onCheckAllSources(targets)
            },
            modifier = Modifier.weight(1f),
          )
          BatchBarButton(
            label = "删除 ($count)",
            enabled = count > 0,
            danger = true,
            onClick = { confirmBatchDelete = true },
            modifier = Modifier.weight(1.35f),
          )
        }
      }
    }
  }

  if (confirmBatchDelete && validSelectedUrls.isNotEmpty()) {
    AlertDialog(
      onDismissRequest = { confirmBatchDelete = false },
      containerColor = colors.surface,
      title = { Text("删除所选书源", style = ArchiveType.featuredBookTitle, color = colors.inkPrimary) },
      text = {
        Text(
          text = "确定删除已选中的 ${validSelectedUrls.size} 个书源吗？此操作不可撤销。",
          style = ArchiveType.body,
          color = colors.inkSecondary,
        )
      },
      confirmButton = {
        TextButton(onClick = {
          val toDelete = validSelectedUrls
          confirmBatchDelete = false
          selectionMode = false
          selectedUrls = emptySet()
          onDeleteSourcesBatch(toDelete)
        }) { Text("确认删除", color = colors.statusError) }
      },
      dismissButton = {
        TextButton(onClick = { confirmBatchDelete = false }) { Text("取消", color = colors.inkMuted) }
      },
    )
  }

  // 网络 URL 导入弹窗
  if (showUrlDialog) {
    AlertDialog(
      onDismissRequest = { if (!isImportingUrl) showUrlDialog = false },
      containerColor = colors.surface,
      title = { Text("网络 URL 导入书源", style = ArchiveType.featuredBookTitle, color = colors.inkPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "支持 Legado 3.0 标准 JSON 直链（GitHub Raw / jsDelivr / 源仓库链接）。",
            style = ArchiveType.caption,
            color = colors.inkSecondary,
          )
          OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            placeholder = { Text("https://...", style = ArchiveType.caption) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        TextButton(
          enabled = !isImportingUrl && urlInput.isNotBlank(),
          onClick = {
            onImportUrl(urlInput)
            showUrlDialog = false
            urlInput = ""
          },
        ) {
          Text(if (isImportingUrl) "拉取中…" else "拉取并导入", color = colors.inkPrimary)
        }
      },
      dismissButton = {
        TextButton(onClick = { showUrlDialog = false }) { Text("取消", color = colors.inkMuted) }
      },
    )
  }

  // 粘贴 JSON 导入弹窗
  if (showPasteDialog) {
    AlertDialog(
      onDismissRequest = { showPasteDialog = false },
      containerColor = colors.surface,
      title = { Text("粘贴 JSON 书源", style = ArchiveType.featuredBookTitle, color = colors.inkPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "粘贴单个书源对象 `{...}` 或书源数组 `[{...}]`。",
            style = ArchiveType.caption,
            color = colors.inkSecondary,
          )
          OutlinedTextField(
            value = jsonInput,
            onValueChange = { jsonInput = it },
            placeholder = { Text("[{\"bookSourceName\": \"...\", ...}]", style = ArchiveType.indexMeta) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 240.dp),
          )
        }
      },
      confirmButton = {
        TextButton(
          enabled = jsonInput.isNotBlank(),
          onClick = {
            onImportJsonText(jsonInput)
            showPasteDialog = false
            jsonInput = ""
          },
        ) { Text("解析导入", color = colors.inkPrimary) }
      },
      dismissButton = {
        TextButton(onClick = { showPasteDialog = false }) { Text("取消", color = colors.inkMuted) }
      },
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InstalledSourceRow(
  source: LegadoBookSource,
  checkResult: SourceCheckResult?,
  selectionMode: Boolean = false,
  isSelected: Boolean = false,
  onSelectToggle: () -> Unit = {},
  onEnterSelection: () -> Unit = {},
  onToggle: () -> Unit,
  onCheck: () -> Unit,
  onVerify: () -> Unit,
  onEdit: () -> Unit,
  onDelete: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(ArchiveRadius.card))
      .background(if (isSelected) colors.surfaceRaised else colors.surface.copy(alpha = 0.92f))
      .border(
        width = if (isSelected) 1.2.dp else 0.75.dp,
        color = if (isSelected) colors.inkPrimary else colors.hairline,
        shape = RoundedCornerShape(ArchiveRadius.card),
      )
      .combinedClickable(
        onClick = { if (selectionMode) onSelectToggle() else onEdit() },
        onLongClick = { if (!selectionMode) onEnterSelection() else onSelectToggle() },
      )
      .padding(horizontal = ArchiveSpacing.sm, vertical = 12.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      if (selectionMode) {
        Box(
          modifier = Modifier
            .size(20.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(if (isSelected) colors.primaryButtonBg else colors.surfaceSubtle)
            .border(1.dp, if (isSelected) colors.primaryButtonBg else colors.borderStrong, RoundedCornerShape(5.dp)),
          contentAlignment = Alignment.Center,
        ) {
          if (isSelected) {
            Icon(ArchiveIcons.Check, contentDescription = null, tint = colors.primaryButtonFg, modifier = Modifier.size(13.dp))
          }
        }
        Spacer(modifier = Modifier.width(10.dp))
      } else {
        val dotColor = when (checkResult?.state) {
          SourceHealthState.OK -> colors.statusOk
          SourceHealthState.SLOW, SourceHealthState.NEEDS_AUTH -> colors.statusWarn
          SourceHealthState.FAILED -> colors.statusError
          SourceHealthState.CHECKING -> colors.inkSecondary
          null, SourceHealthState.UNKNOWN -> if (source.enabled) colors.inkPrimary else colors.inkMuted.copy(alpha = 0.38f)
        }
        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor))
        Spacer(modifier = Modifier.width(8.dp))
      }
      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = source.bookSourceName,
            style = ArchiveType.cardTitle,
            color = if (source.enabled) colors.inkPrimary else colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = if (source.mediaType == MediaType.COMIC) "漫画" else "小说",
            style = ArchiveType.indexMeta,
            color = colors.inkMuted,
            modifier = Modifier
              .clip(RoundedCornerShape(4.dp))
              .background(colors.surfaceSubtle)
              .padding(horizontal = 5.dp, vertical = 1.dp),
          )
          if (!source.enabled) {
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = "已停用",
              style = ArchiveType.indexMeta,
              color = colors.inkMuted,
              modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceSubtle)
                .border(0.5.dp, colors.hairline, RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp),
            )
          }
          if (source.supportsExplore && !source.isBuiltinApi) {
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = "发现",
              style = ArchiveType.indexMeta,
              color = colors.inkMuted,
              modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceSubtle)
                .padding(horizontal = 4.dp, vertical = 1.dp),
            )
          }
          if (source.isBuiltinApi) {
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = "API",
              style = ArchiveType.indexMeta,
              color = colors.inkMuted,
              modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceSubtle)
                .padding(horizontal = 5.dp, vertical = 1.dp),
            )
          }
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = source.bookSourceUrl,
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (!selectionMode) {
        Switch(
          checked = source.enabled,
          onCheckedChange = { onToggle() },
          colors = SwitchDefaults.colors(
            checkedThumbColor = colors.primaryButtonFg,
            checkedTrackColor = colors.primaryButtonBg,
            uncheckedThumbColor = colors.inkMuted,
            uncheckedTrackColor = colors.surfaceSubtle,
            uncheckedBorderColor = colors.borderStrong,
          ),
        )
      }
    }

    if (!source.bookSourceComment.isNullOrBlank()) {
      Spacer(modifier = Modifier.height(5.dp))
      Text(
        text = source.bookSourceComment,
        style = ArchiveType.caption,
        color = colors.inkSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Spacer(modifier = Modifier.height(8.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      val statusText = when (checkResult?.state) {
        SourceHealthState.CHECKING -> checkResult.message.ifBlank { "校验中…" }
        SourceHealthState.OK -> if (checkResult.latencyMs > 0L) "${checkResult.message} · ${checkResult.latencyMs}ms" else checkResult.message
        SourceHealthState.SLOW -> "${checkResult.message} · ${checkResult.latencyMs}ms"
        SourceHealthState.NEEDS_AUTH -> checkResult.message.ifBlank { "需打开网页登录或写入 Cookie" }
        SourceHealthState.FAILED -> "失效 · ${checkResult.message}"
        null, SourceHealthState.UNKNOWN -> "分组：${source.displayGroup}"
      }
      val statusColor = when (checkResult?.state) {
        SourceHealthState.OK -> colors.statusOk
        SourceHealthState.SLOW, SourceHealthState.NEEDS_AUTH -> colors.statusWarn
        SourceHealthState.FAILED -> colors.statusError
        else -> colors.inkMuted
      }
      Text(
        text = statusText,
        style = ArchiveType.indexMeta,
        color = statusColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      if (!selectionMode) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
          if (!source.isBuiltinApi && source.bookSourceUrl.startsWith("http")) {
            val needsAuth = checkResult?.state == SourceHealthState.NEEDS_AUTH
            Text(
              text = when {
                needsAuth -> "去验证"
                !source.loginUrl.isNullOrBlank() -> "登录"
                else -> "网页"
              },
              style = ArchiveType.caption,
              color = if (needsAuth) colors.statusWarn else colors.inkSecondary,
              modifier = Modifier.clickable(onClick = onVerify),
            )
          }
          Text("测速", style = ArchiveType.caption, color = colors.inkSecondary, modifier = Modifier.clickable(onClick = onCheck))
          Text("编辑", style = ArchiveType.caption, color = colors.inkPrimary, modifier = Modifier.clickable(onClick = onEdit))
          Text("删除", style = ArchiveType.caption, color = colors.inkMuted, modifier = Modifier.clickable(onClick = onDelete))
        }
      }
    }
  }
}

@Composable
private fun BatchBarButton(
  label: String,
  enabled: Boolean,
  danger: Boolean = false,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  val bg = when {
    !enabled -> colors.surfaceSubtle
    danger -> colors.statusError
    else -> colors.surfaceRaised
  }
  val fg = when {
    !enabled -> colors.inkMuted.copy(alpha = 0.5f)
    danger -> colors.primaryButtonFg
    else -> colors.inkPrimary
  }
  Box(
    modifier = modifier
      .height(38.dp)
      .clip(RoundedCornerShape(8.dp))
      .background(bg)
      .border(0.7.dp, if (danger && enabled) colors.statusError else colors.hairline, RoundedCornerShape(8.dp))
      .clickable(enabled = enabled, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Text(text = label, style = ArchiveType.caption, color = fg, maxLines = 1)
  }
}

@Composable
private fun SubscriptionCard(
  subscription: SourceSubscription,
  isImporting: Boolean,
  onImport: () -> Unit,
  onCopyUrl: () -> Unit,
  onOpenBrowser: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(ArchiveRadius.card))
      .background(colors.surface.copy(alpha = 0.94f))
      .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
      .padding(ArchiveSpacing.md),
  ) {
    Text(text = subscription.name, style = ArchiveType.cardTitle, color = colors.inkPrimary)
    Spacer(modifier = Modifier.height(2.dp))
    Text(
      text = "${subscription.maintainer} · ${subscription.mediaScope} · ${subscription.estimatedCount}",
      style = ArchiveType.indexMeta,
      color = colors.inkMuted,
    )
    Spacer(modifier = Modifier.height(8.dp))
    Text(text = subscription.description, style = ArchiveType.caption, color = colors.inkSecondary)
    Spacer(modifier = Modifier.height(8.dp))
    Text(
      text = subscription.url,
      style = ArchiveType.indexMeta,
      color = colors.inkMuted,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(6.dp))
        .background(colors.surfaceSubtle)
        .padding(horizontal = 8.dp, vertical = 5.dp),
    )
    Spacer(modifier = Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      if (subscription.directJson) {
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.primaryButtonBg)
            .clickable(enabled = !isImporting, onClick = onImport)
            .padding(horizontal = 14.dp, vertical = 7.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (isImporting) {
            CircularProgressIndicator(color = colors.primaryButtonFg, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
            Spacer(modifier = Modifier.width(6.dp))
          }
          Text(
            text = if (isImporting) "拉取中…" else "一键导入",
            style = ArchiveType.caption,
            color = colors.primaryButtonFg,
          )
        }
      } else {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.primaryButtonBg)
            .clickable(onClick = onOpenBrowser)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        ) {
          Text("打开发布页", style = ArchiveType.caption, color = colors.primaryButtonFg)
        }
      }
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(8.dp))
          .background(colors.surfaceSubtle)
          .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
          .clickable(onClick = onCopyUrl)
          .padding(horizontal = 12.dp, vertical = 7.dp),
      ) {
        Text("复制链接", style = ArchiveType.caption, color = colors.inkPrimary)
      }
      if (subscription.directJson && !subscription.homepageUrl.isNullOrBlank()) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onOpenBrowser)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        ) {
          Text("仓库 ↗", style = ArchiveType.caption, color = colors.inkMuted)
        }
      }
    }
  }
}
