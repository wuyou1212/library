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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.style.TextAlign
import coil.compose.AsyncImage
import coil.request.ImageRequest
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.sujuan.archive.data.model.TvBoxActionDialogState
import com.sujuan.archive.data.model.VideoFeedMode
import com.sujuan.archive.data.model.VideoItem
import com.sujuan.archive.data.model.VideoSource
import com.sujuan.archive.data.model.VideoSourceKind
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import com.sujuan.archive.ui.components.CircleIconAction
import com.sujuan.archive.ui.components.VideoPosterImage
import com.sujuan.archive.ui.components.formatVideoDuration
import com.sujuan.archive.ui.state.VideoUiState
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

private enum class VideoSubTab(val label: String) {
  CATALOG("片库"),
  LIVE("直播"),
  WATCHLIST("追番"),
  LOCAL("本地"),
}

/**
 * Tab 2 · 放映室（v2.2.0 · 参考 FongMi / OK影视 架构 + 图书馆纸墨美学）：
 * - 顶栏一键换站点胶囊（如 `玩偶哥哥 · 4K弹幕 ▾`），点击弹出带搜索的站点速切抽屉（支持 50+ TVBox 站点秒切）
 * - 真实分类标签横滑条（直接渲染 TVBox `homeContent` / 苹果 CMS `class` 分类）
 * - 高密度 3 列 2:3 电影海报墙（左上角年份/标签角标 + 底边更新状态/画质角标 + 单行清爽片名 + 无限分页）
 * - 独立「直播」频道入口与「追番 / 历史 / 本地视频」，支持一键粘贴 TVBox 接口地址（如 `https://盒子迷.top/饭太硬`）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoScreen(
  state: VideoUiState,
  showNsfw: Boolean,
  onSelectSource: (String) -> Unit,
  onSelectFeedMode: (VideoFeedMode) -> Unit,
  onRefresh: () -> Unit,
  onLoadMore: () -> Unit,
  onOpenVideo: (VideoItem) -> Unit,
  onQuickPlayHero: (VideoItem) -> Unit,
  onToggleWatchlist: (VideoItem) -> Unit,
  onOpenSearch: () -> Unit,
  onOpenSourceManager: () -> Unit,
  onImportLocalVideo: () -> Unit,
  onRemoveLocalVideo: (VideoItem) -> Unit,
  onSelectCategory: (String) -> Unit = {},
  onQuickImportUrl: (String) -> Unit = {},
  onTriggerVideoAction: (VideoItem) -> Unit = {},
  onSubmitActionDialog: (String) -> Unit = {},
  onDismissActionDialog: () -> Unit = {},
  onOpenVideoFolder: (VideoItem) -> Unit = {},
  onPopVideoFolder: () -> Unit = {},
  onOpenActionWebUrl: (url: String, title: String) -> Unit = { _, _ -> },
  customVideoUserAgent: String = "",
  onSetCustomVideoUserAgent: (String) -> Unit = {},
  onRequestStoragePermission: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  @Suppress("DEPRECATION")
  val clipboard = LocalClipboardManager.current
  var subTab by remember { mutableStateOf(VideoSubTab.CATALOG) }
  var showSitePicker by remember { mutableStateOf(false) }
  var showQuickConfigDialog by remember { mutableStateOf(false) }
  var configUrlInput by remember { mutableStateOf("") }

  val handleItemClick: (VideoItem) -> Unit = { item ->
    when {
      item.isAction -> onTriggerVideoAction(item)
      item.isFolder -> onOpenVideoFolder(item)
      else -> onOpenVideo(item)
    }
  }

  val visibleSources = remember(state.sources, showNsfw) {
    state.sources.filter { it.enabled && it.isSupportedRuntime && (showNsfw || !it.isNsfw) }
  }
  val vodSources = remember(visibleSources) {
    visibleSources.filter { it.kind != VideoSourceKind.M3U_PLAYLIST }
  }
  val liveSources = remember(visibleSources) {
    visibleSources.filter { it.kind == VideoSourceKind.M3U_PLAYLIST }
  }
  val externalSourceCount = remember(state.sources) {
    state.sources.count { it.kind != VideoSourceKind.BUILTIN_OPEN && it.isSupportedRuntime }
  }
  val activeSource = remember(state.sources, state.selectedSourceId) {
    state.sources.firstOrNull { it.id == state.selectedSourceId } ?: visibleSources.firstOrNull()
  }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(bottom = ArchiveSpacing.dockClearance + 12.dp),
  ) {
    // ===== 1. 旗舰顶栏（对标 OK影视：左侧一键换站点胶囊 + 右侧 3 枚精简圆形功能键） =====
    item(key = "header") {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = ArchiveSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        // 一键换站点胶囊（点开弹出带搜索的站点速切抽屉）
        Row(
          modifier = Modifier
            .weight(1f)
            .height(40.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(colors.surface)
            .border(0.75.dp, colors.hairline, RoundedCornerShape(999.dp))
            .clickable { showSitePicker = true }
            .padding(horizontal = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = ArchiveIcons.FilmReel,
            contentDescription = null,
            tint = colors.inkPrimary,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(7.dp))
          Text(
            text = activeSource?.name ?: "选择影视站点",
            style = ArchiveType.control,
            fontWeight = FontWeight.Medium,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          if (activeSource != null) {
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = activeSource.kind.badge,
              style = ArchiveType.indexMeta,
              fontSize = 9.sp,
              color = colors.inkMuted,
              modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceRaised)
                .padding(horizontal = 5.dp, vertical = 1.dp),
            )
          }
          Spacer(modifier = Modifier.width(4.dp))
          Icon(
            imageVector = ArchiveIcons.ChevronDown,
            contentDescription = "切换站点",
            tint = colors.inkMuted,
            modifier = Modifier.size(14.dp),
          )
        }

        CircleIconAction(
          icon = ArchiveIcons.Search,
          contentDescription = "聚合搜片",
          onClick = onOpenSearch,
        )
        CircleIconAction(
          icon = ArchiveIcons.Link,
          contentDescription = "配置接口地址",
          onClick = { showQuickConfigDialog = true },
        )
        CircleIconAction(
          icon = ArchiveIcons.GlobeSource,
          contentDescription = "扩展与源管理",
          onClick = onOpenSourceManager,
        )
      }
    }

    // ===== 2. 四段式子视图：片库 / 直播 / 追番 / 本地 =====
    item(key = "subtabs") {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = ArchiveSpacing.pageHorizontal)
          .clip(RoundedCornerShape(ArchiveRadius.control))
          .background(colors.surfaceSubtle)
          .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.control))
          .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        VideoSubTab.entries.forEach { tab ->
          val selected = tab == subTab
          val countText = when (tab) {
            VideoSubTab.CATALOG -> ""
            VideoSubTab.LIVE -> if (liveSources.isNotEmpty()) " ${liveSources.size}" else ""
            VideoSubTab.WATCHLIST -> if (state.watchlist.isNotEmpty()) " ${state.watchlist.size}" else ""
            VideoSubTab.LOCAL -> if (state.localVideos.isNotEmpty()) " ${state.localVideos.size}" else ""
          }
          Box(
            modifier = Modifier
              .weight(1f)
              .height(34.dp)
              .clip(RoundedCornerShape(7.dp))
              .background(if (selected) colors.surface else Color.Transparent)
              .then(if (selected) Modifier.border(0.6.dp, colors.hairline, RoundedCornerShape(7.dp)) else Modifier)
              .clickable(role = Role.Tab) {
                subTab = tab
                if (tab == VideoSubTab.LIVE && liveSources.isNotEmpty() && activeSource?.kind != VideoSourceKind.M3U_PLAYLIST) {
                  onSelectSource(liveSources.first().id)
                } else if (tab == VideoSubTab.CATALOG && activeSource?.kind == VideoSourceKind.M3U_PLAYLIST && vodSources.isNotEmpty()) {
                  onSelectSource(vodSources.first().id)
                }
              },
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "${tab.label}$countText",
              style = ArchiveType.caption,
              fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
              color = if (selected) colors.inkPrimary else colors.inkSecondary,
              maxLines = 1,
            )
          }
        }
      }
      Spacer(modifier = Modifier.height(10.dp))
    }

    when (subTab) {
      VideoSubTab.CATALOG -> {
        // 真实分类标签横滑栏（完全对标 OK影视 首页分类胶囊：推荐 / 电影 / 剧集 / 动漫 / 综艺…）
        item(key = "category_strip") {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState())
              .padding(horizontal = ArchiveSpacing.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (state.feedCategories.isNotEmpty()) {
              CategoryPill(
                label = "推荐",
                selected = state.selectedCategoryId.isEmpty(),
                onClick = { onSelectCategory("") },
              )
              state.feedCategories.forEach { cat ->
                CategoryPill(
                  label = cat.name,
                  selected = state.selectedCategoryId == cat.id,
                  onClick = { onSelectCategory(cat.id) },
                )
              }
            } else {
              VideoFeedMode.entries.forEach { mode ->
                CategoryPill(
                  label = mode.label,
                  selected = state.feedMode == mode,
                  onClick = { onSelectFeedMode(mode) },
                )
              }
            }
            // 快捷刷新按钮
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(colors.surface)
                .border(0.7.dp, colors.hairline, RoundedCornerShape(999.dp))
                .clickable(onClick = onRefresh)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
              Text("刷新", style = ArchiveType.indexMeta, color = colors.inkSecondary)
            }
          }
          Spacer(modifier = Modifier.height(10.dp))
        }

        // 若尚未导入任何 TVBox / Mangayomi 外部接口，给出一步到位配置条
        if (externalSourceCount == 0) {
          item(key = "quick_config_banner") {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ArchiveSpacing.pageHorizontal)
                .clip(RoundedCornerShape(ArchiveRadius.card))
                .background(colors.surface)
                .border(0.75.dp, colors.borderStrong, RoundedCornerShape(ArchiveRadius.card))
                .clickable { showQuickConfigDialog = true }
                .padding(horizontal = 14.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "配置 TVBox 接口或 Mangayomi 影视仓",
                  style = ArchiveType.cardTitle,
                  color = colors.inkPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                  text = "支持 TVBox 单/多仓（含 Spider JAR / 中文域名 / 4K 站点）、苹果 CMS 与直播源",
                  style = ArchiveType.indexMeta,
                  color = colors.inkMuted,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Spacer(modifier = Modifier.width(8.dp))
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(7.dp))
                  .background(colors.primaryButtonBg)
                  .padding(horizontal = 10.dp, vertical = 6.dp),
              ) {
                Text("立即配置", style = ArchiveType.indexMeta, color = colors.primaryButtonFg)
              }
            }
            Spacer(modifier = Modifier.height(12.dp))
          }
        }

        // 文件夹面包屑返回条（浏览 TVBox 网盘/目录站点时展示）
        if (state.folderStack.isNotEmpty()) {
          item(key = "folder_breadcrumb") {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surface)
                .border(0.75.dp, colors.borderStrong, RoundedCornerShape(10.dp))
                .clickable(onClick = onPopVideoFolder)
                .padding(horizontal = 12.dp, vertical = 9.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = ArchiveIcons.ArrowBack,
                contentDescription = "返回上级",
                tint = colors.inkPrimary,
                modifier = Modifier.size(16.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = "返回上级 · ${state.folderStack.joinToString(" / ") { it.second }}",
                style = ArchiveType.caption,
                fontWeight = FontWeight.Medium,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Spacer(modifier = Modifier.height(6.dp))
          }
        }

        // 当存在 TVBox Spider 影视源且未开启外部存储权限时，顶部提示克制引导条（保障夸克/UC/阿里等网盘扫码 Cookie 正常落盘保存）
        val hasTvBoxSpider = state.sources.any { it.kind == VideoSourceKind.TVBOX_SPIDER }
        if (hasTvBoxSpider && !state.hasStoragePermission) {
          item(key = "storage_perm_banner") {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceRaised)
                .border(0.75.dp, colors.borderStrong, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "需要存储权限以保存网盘登录状态",
                  style = ArchiveType.caption,
                  fontWeight = FontWeight.Medium,
                  color = colors.inkPrimary,
                )
                Text(
                  text = "夸克、UC、阿里等网盘扫码授权后需写入本地配置文件",
                  style = ArchiveType.indexMeta,
                  color = colors.inkMuted,
                )
              }
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .background(colors.primaryButtonBg)
                  .clickable(onClick = onRequestStoragePermission)
                  .padding(horizontal = 11.dp, vertical = 6.dp),
              ) {
                Text("立即授权", style = ArchiveType.indexMeta, color = colors.primaryButtonFg)
              }
            }
          }
        }

        // 执行配置/网盘授权动作时的轻量加载条
        if (state.isRunningAction) {
          item(key = "action_running") {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceRaised)
                .border(0.75.dp, colors.hairline, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              CircularProgressIndicator(
                color = colors.inkPrimary,
                strokeWidth = 1.6.dp,
                modifier = Modifier.size(14.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text("正在响应站点配置操作…", style = ArchiveType.caption, color = colors.inkSecondary)
            }
          }
        }

        // 紧凑继续观看条（仅在有观看记录且在推荐首页时展示）
        if (state.history.isNotEmpty() && state.selectedCategoryId.isEmpty()) {
          item(key = "continue_strip") {
            Column(modifier = Modifier.fillMaxWidth()) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = ArchiveSpacing.pageHorizontal),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text("继续观看", style = ArchiveType.caption, fontWeight = FontWeight.Medium, color = colors.inkSecondary)
                Text(
                  text = "共 ${state.history.size} 部",
                  style = ArchiveType.indexMeta,
                  color = colors.inkMuted,
                )
              }
              Spacer(modifier = Modifier.height(6.dp))
              LazyRow(
                contentPadding = PaddingValues(horizontal = ArchiveSpacing.pageHorizontal),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                items(state.history.take(8), key = { "hist:${it.id}" }) { item ->
                  CompactContinueCard(item = item, onClick = { onOpenVideo(item) })
                }
              }
              Spacer(modifier = Modifier.height(12.dp))
            }
          }
        }

        // ===== 3. 高密度 3 列 2:3 电影海报墙（对标 OK影视，爽快高效刷片） =====
        when {
          visibleSources.isEmpty() && state.feedItems.isEmpty() && !state.isLoadingFeed -> {
            item(key = "no_video_sources") {
              EmptyCinemaCard(
                title = "尚未添加影视片源",
                hint = "点击下方一键粘贴 TVBox 单/多仓接口地址（支持 Spider JAR、加密配置、中文域名）、Mangayomi 仓库、苹果 CMS 或 M3U 直播源。",
                actionLabel = "配置片源接口",
                onAction = { showQuickConfigDialog = true },
              )
            }
          }
          state.isLoadingFeed && state.feedItems.isEmpty() -> {
            item(key = "loading_wall") {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 56.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                CircularProgressIndicator(color = colors.inkPrimary, strokeWidth = 1.8.dp, modifier = Modifier.size(24.dp))
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                  text = "正在加载「${activeSource?.name.orEmpty()}」片库…",
                  style = ArchiveType.caption,
                  color = colors.inkMuted,
                )
                if (activeSource?.kind == VideoSourceKind.TVBOX_SPIDER) {
                  Spacer(modifier = Modifier.height(4.dp))
                  Text(
                    text = "首次使用该接口需下载并初始化 Spider 插件，约需数秒",
                    style = ArchiveType.indexMeta,
                    color = colors.inkMuted,
                  )
                }
              }
            }
          }
          state.feedError != null && state.feedItems.isEmpty() -> {
            item(key = "error_wall") {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 20.dp)
                  .clip(RoundedCornerShape(ArchiveRadius.card))
                  .background(colors.surface)
                  .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
                  .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                Text("当前站点暂时未能拉取片单", style = ArchiveType.cardTitle, color = colors.inkPrimary)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                  text = state.feedError,
                  style = ArchiveType.caption,
                  color = colors.inkMuted,
                  maxLines = 4,
                  overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(8.dp))
                      .background(colors.primaryButtonBg)
                      .clickable(onClick = onRefresh)
                      .padding(horizontal = 16.dp, vertical = 8.dp),
                  ) {
                    Text("重试", style = ArchiveType.caption, color = colors.primaryButtonFg)
                  }
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(8.dp))
                      .border(0.75.dp, colors.borderStrong, RoundedCornerShape(8.dp))
                      .clickable { showSitePicker = true }
                      .padding(horizontal = 14.dp, vertical = 8.dp),
                  ) {
                    Text("切换站点", style = ArchiveType.caption, color = colors.inkPrimary)
                  }
                }
              }
            }
          }
          else -> {
            // 智能识别当前列表渲染形态：oval 圆形网盘配置图标 / 宽幅 rect 配置卡 / 3 列标准 2:3 影视海报墙
            val effectiveStyleType = state.feedStyleType
              .ifBlank { state.feedItems.firstOrNull()?.styleType.orEmpty() }
              .ifBlank { activeSource?.styleType.orEmpty() }
              .lowercase()
            val effectiveRatio = when {
              state.feedStyleRatio > 0f -> state.feedStyleRatio
              (state.feedItems.firstOrNull()?.styleRatio ?: 0f) > 0f -> state.feedItems.first().styleRatio
              (activeSource?.styleRatio ?: 0f) > 0f -> activeSource!!.styleRatio
              else -> 0f
            }
            val allActionItems = state.feedItems.isNotEmpty() && state.feedItems.all { it.isAction }
            val useOvalGrid = effectiveStyleType == "oval" ||
              (allActionItems && state.feedItems.all { it.posterUrl.isNullOrBlank() })
            val useWideRectGrid = !useOvalGrid && effectiveRatio > 1.08f

            if (useOvalGrid) {
              val rows = state.feedItems.chunked(3)
              items(rows.size, key = { rowIdx -> "oval3_${state.selectedSourceId}_${state.selectedCategoryId}_${state.folderStack.size}_$rowIdx" }) { rowIdx ->
                val rowItems = rows[rowIdx]
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 8.dp),
                  horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                  rowItems.forEachIndexed { colIdx, item ->
                    OvalActionGridCard(
                      item = item,
                      paletteIndex = rowIdx * 3 + colIdx,
                      onClick = { handleItemClick(item) },
                      modifier = Modifier.weight(1f),
                    )
                  }
                  repeat((3 - rowItems.size).coerceAtLeast(0)) {
                    Spacer(modifier = Modifier.weight(1f))
                  }
                }
              }
            } else if (useWideRectGrid) {
              val rows = state.feedItems.chunked(2)
              items(rows.size, key = { rowIdx -> "wide2_${state.selectedSourceId}_${state.selectedCategoryId}_${state.folderStack.size}_$rowIdx" }) { rowIdx ->
                val rowItems = rows[rowIdx]
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 6.dp),
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  rowItems.forEach { item ->
                    WideRectVideoCard(
                      item = item,
                      ratio = effectiveRatio.coerceIn(1.2f, 1.85f),
                      onClick = { handleItemClick(item) },
                      modifier = Modifier.weight(1f),
                    )
                  }
                  if (rowItems.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
              }
            } else {
              val rows = state.feedItems.chunked(3)
              items(rows.size, key = { rowIdx -> "row3_${state.selectedSourceId}_${state.selectedCategoryId}_${state.folderStack.size}_$rowIdx" }) { rowIdx ->
                val rowItems = rows[rowIdx]
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 5.dp),
                  horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                  rowItems.forEach { item ->
                    PosterWallCard3Col(
                      item = item,
                      onClick = { handleItemClick(item) },
                      modifier = Modifier.weight(1f),
                    )
                  }
                  repeat((3 - rowItems.size).coerceAtLeast(0)) {
                    Spacer(modifier = Modifier.weight(1f))
                  }
                }
              }
            }

            if (state.hasMore || state.isLoadingFeed) {
              item(key = "load_more") {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 14.dp),
                  contentAlignment = Alignment.Center,
                ) {
                  if (state.isLoadingFeed) {
                    CircularProgressIndicator(color = colors.inkPrimary, strokeWidth = 1.6.dp, modifier = Modifier.size(18.dp))
                  } else {
                    Box(
                      modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.surface)
                        .border(0.75.dp, colors.hairline, RoundedCornerShape(8.dp))
                        .clickable(onClick = onLoadMore)
                        .padding(horizontal = 20.dp, vertical = 9.dp),
                    ) {
                      Text("加载更多影片 · 第 ${state.page + 1} 页", style = ArchiveType.caption, color = colors.inkPrimary)
                    }
                  }
                }
              }
            }
          }
        }
      }

      VideoSubTab.LIVE -> {
        if (liveSources.isEmpty()) {
          item(key = "empty_live") {
            EmptyCinemaCard(
              title = "暂无直播频道源",
              hint = "导入含 lives 直播单的 TVBox 配置（如饭太硬）或任意 M3U / #genre# 频道单即可观看。",
              actionLabel = "配置直播接口",
              onAction = { showQuickConfigDialog = true },
            )
          }
        } else {
          item(key = "live_source_strip") {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = ArchiveSpacing.pageHorizontal),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              liveSources.forEach { src ->
                CategoryPill(
                  label = src.name,
                  selected = src.id == activeSource?.id,
                  onClick = { onSelectSource(src.id) },
                )
              }
            }
            Spacer(modifier = Modifier.height(10.dp))
          }
          if (state.isLoadingFeed && state.feedItems.isEmpty()) {
            item(key = "live_loading") {
              Box(modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.inkPrimary, strokeWidth = 1.6.dp, modifier = Modifier.size(22.dp))
              }
            }
          } else {
            val grouped = state.feedItems.groupBy { it.status.ifBlank { "直播频道" } }
            grouped.forEach { (groupName, channels) ->
              item(key = "live_grp_$groupName") {
                Text(
                  text = "$groupName · ${channels.size}",
                  style = ArchiveType.caption,
                  fontWeight = FontWeight.Medium,
                  color = colors.inkSecondary,
                  modifier = Modifier.padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 6.dp),
                )
              }
              items(channels.chunked(2), key = { row -> "live_row_${groupName}_${row.first().id}" }) { row ->
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  row.forEach { ch ->
                    Row(
                      modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(colors.surface)
                        .border(0.7.dp, colors.hairline, RoundedCornerShape(9.dp))
                        .clickable { onOpenVideo(ch) }
                        .padding(horizontal = 11.dp, vertical = 11.dp),
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Box(
                        modifier = Modifier
                          .size(6.dp)
                          .clip(CircleShape)
                          .background(colors.statusOk),
                      )
                      Spacer(modifier = Modifier.width(8.dp))
                      Text(
                        text = ch.title,
                        style = ArchiveType.caption,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                      )
                    }
                  }
                  if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
              }
            }
          }
        }
      }

      VideoSubTab.WATCHLIST -> {
        if (state.history.isNotEmpty()) {
          item(key = "hist_header") {
            Text(
              text = "最近观看 · ${state.history.size}",
              style = ArchiveType.caption,
              fontWeight = FontWeight.Medium,
              color = colors.inkSecondary,
              modifier = Modifier.padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 6.dp),
            )
          }
          item(key = "hist_row") {
            LazyRow(
              contentPadding = PaddingValues(horizontal = ArchiveSpacing.pageHorizontal),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              items(state.history.take(12), key = { "w_hist:${it.id}" }) { item ->
                CompactContinueCard(item = item, onClick = { onOpenVideo(item) })
              }
            }
            Spacer(modifier = Modifier.height(14.dp))
          }
        }

        if (state.watchlist.isEmpty()) {
          item(key = "empty_watchlist") {
            EmptyCinemaCard(
              title = "追番片单为空",
              hint = "在任意影片详情或播放页点击「追番」即可收藏，随时续播。",
              actionLabel = "去逛片库",
              onAction = { subTab = VideoSubTab.CATALOG },
            )
          }
        } else {
          val wRows = state.watchlist.chunked(3)
          items(wRows.size, key = { idx -> "watch_row_$idx" }) { idx ->
            val row = wRows[idx]
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 5.dp),
              horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
              row.forEach { item ->
                PosterWallCard3Col(item = item, onClick = { onOpenVideo(item) }, modifier = Modifier.weight(1f))
              }
              repeat((3 - row.size).coerceAtLeast(0)) { Spacer(modifier = Modifier.weight(1f)) }
            }
          }
        }
      }

      VideoSubTab.LOCAL -> {
        item(key = "local_import_row") {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp)
              .clip(RoundedCornerShape(ArchiveRadius.card))
              .background(colors.surface)
              .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
              .clickable(onClick = onImportLocalVideo)
              .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(ArchiveIcons.FileImport, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text("导入手机本地视频", style = ArchiveType.cardTitle, color = colors.inkPrimary)
              Text("支持 MP4 / MKV / WebM / MOV / M3U8，离线直播", style = ArchiveType.indexMeta, color = colors.inkMuted)
            }
            Icon(ArchiveIcons.ChevronRight, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(16.dp))
          }
          Spacer(modifier = Modifier.height(10.dp))
        }
        if (state.localVideos.isEmpty()) {
          item(key = "empty_local") {
            EmptyCinemaCard(
              title = "暂无本地影片",
              hint = "点击上方导入手机里的电影或番剧视频文件。",
              actionLabel = "选择本地视频",
              onAction = onImportLocalVideo,
            )
          }
        } else {
          items(state.localVideos, key = { it.id }) { lv ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surface)
                .border(0.75.dp, colors.hairline, RoundedCornerShape(10.dp))
                .clickable { onOpenVideo(lv) }
                .padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(ArchiveIcons.FilmReel, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(10.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(lv.title, style = ArchiveType.cardTitle, color = colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(lv.metaSummary().ifBlank { "本地视频" }, style = ArchiveType.indexMeta, color = colors.inkMuted)
              }
              Text(
                text = "移除",
                style = ArchiveType.indexMeta,
                color = colors.statusError,
                modifier = Modifier
                  .clickable { onRemoveLocalVideo(lv) }
                  .padding(horizontal = 6.dp, vertical = 4.dp),
              )
            }
          }
        }
      }
    }
  }

  // ===== 站点速切抽屉（对标 OK影视 一键切换 50+ TVBox 站点，带站内实时检索） =====
  if (showSitePicker) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var siteQuery by remember { mutableStateOf("") }
    var onlyVod by remember { mutableStateOf(false) }
    val filteredSites = remember(visibleSources, siteQuery, onlyVod) {
      val q = siteQuery.trim()
      visibleSources.filter { src ->
        (!onlyVod || src.kind != VideoSourceKind.M3U_PLAYLIST) &&
          (q.isEmpty() || src.name.contains(q, true) || src.kind.label.contains(q, true) || src.notes.contains(q, true))
      }
    }
    ModalBottomSheet(
      onDismissRequest = { showSitePicker = false },
      sheetState = sheetState,
      containerColor = colors.background,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 340.dp, max = 580.dp)
          .navigationBarsPadding()
          .padding(horizontal = ArchiveSpacing.pageHorizontal),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column {
            Text("切换影视站点", style = ArchiveType.sectionTitle, color = colors.inkPrimary)
            Text("共 ${visibleSources.size} 个可用站点", style = ArchiveType.indexMeta, color = colors.inkMuted)
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(if (onlyVod) colors.primaryButtonBg else colors.surface)
                .border(0.75.dp, colors.hairline, RoundedCornerShape(7.dp))
                .clickable { onlyVod = !onlyVod }
                .padding(horizontal = 9.dp, vertical = 5.dp),
            ) {
              Text("仅点播", style = ArchiveType.indexMeta, color = if (onlyVod) colors.primaryButtonFg else colors.inkPrimary)
            }
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(colors.primaryButtonBg)
                .clickable {
                  showSitePicker = false
                  showQuickConfigDialog = true
                }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
              Text("+ 接口地址", style = ArchiveType.indexMeta, color = colors.primaryButtonFg)
            }
          }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(colors.surface)
            .border(0.75.dp, colors.hairline, RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(ArchiveIcons.Search, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(15.dp))
          Spacer(modifier = Modifier.width(6.dp))
          BasicTextField(
            value = siteQuery,
            onValueChange = { siteQuery = it },
            singleLine = true,
            textStyle = ArchiveType.caption.copy(color = colors.inkPrimary),
            cursorBrush = SolidColor(colors.inkPrimary),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
              if (siteQuery.isEmpty()) Text("搜索站点名（如 玩偶、厂长、立播、豆瓣）…", style = ArchiveType.caption, color = colors.inkMuted)
              inner()
            },
          )
        }
        Spacer(modifier = Modifier.height(10.dp))
        LazyColumn(
          modifier = Modifier.fillMaxWidth().weight(1f),
          contentPadding = PaddingValues(bottom = 24.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          items(filteredSites.chunked(2), key = { r -> "sp_${r.first().id}" }) { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              row.forEach { src ->
                val selected = src.id == activeSource?.id
                Row(
                  modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (selected) colors.primaryButtonBg else colors.surface)
                    .border(0.75.dp, if (selected) colors.primaryButtonBg else colors.hairline, RoundedCornerShape(9.dp))
                    .clickable {
                      showSitePicker = false
                      if (src.kind == VideoSourceKind.M3U_PLAYLIST) subTab = VideoSubTab.LIVE
                      else subTab = VideoSubTab.CATALOG
                      onSelectSource(src.id)
                    }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = src.name,
                      style = ArchiveType.caption,
                      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                      color = if (selected) colors.primaryButtonFg else colors.inkPrimary,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                      text = src.kind.label,
                      style = ArchiveType.indexMeta,
                      fontSize = 9.sp,
                      color = if (selected) colors.primaryButtonFg.copy(alpha = 0.72f) else colors.inkMuted,
                      maxLines = 1,
                    )
                  }
                  if (selected) {
                    Icon(ArchiveIcons.Check, contentDescription = null, tint = colors.primaryButtonFg, modifier = Modifier.size(14.dp))
                  }
                }
              }
              if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
          }
        }
      }
    }
  }

  // ===== 快捷配置 TVBox 接口 / 仓地址弹窗（支持剪贴板粘贴 + 请求 UA 切换） =====
  if (showQuickConfigDialog) {
    AlertDialog(
      onDismissRequest = { showQuickConfigDialog = false },
      containerColor = colors.surface,
      titleContentColor = colors.inkPrimary,
      textContentColor = colors.inkSecondary,
      title = { Text("配置影视接口地址", style = ArchiveType.sectionTitle) },
      text = {
        Column {
          Text(
            text = "粘贴 TVBox 单仓/多仓配置地址（支持饭太硬、欧歌/装歌、中文域名、Spider JAR、2423 加密与伪装图）、Mangayomi、苹果 CMS 或 M3U 链接：",
            style = ArchiveType.caption,
            color = colors.inkSecondary,
          )
          Spacer(modifier = Modifier.height(10.dp))
          OutlinedTextField(
            value = configUrlInput,
            onValueChange = { configUrlInput = it },
            placeholder = { Text("https://...", style = ArchiveType.caption, color = colors.inkMuted) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          Spacer(modifier = Modifier.height(8.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(colors.surfaceRaised)
                .border(0.7.dp, colors.hairline, RoundedCornerShape(7.dp))
                .clickable {
                  val clip = clipboard.getText()?.text?.trim().orEmpty()
                  if (clip.isNotEmpty()) configUrlInput = clip
                }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
              Text("粘贴剪贴板", style = ArchiveType.indexMeta, color = colors.inkPrimary)
            }
            if (configUrlInput.isNotEmpty()) {
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(7.dp))
                  .background(colors.surfaceSubtle)
                  .clickable { configUrlInput = "" }
                  .padding(horizontal = 8.dp, vertical = 5.dp),
              ) {
                Text("清空", style = ArchiveType.indexMeta, color = colors.inkMuted)
              }
            }
          }
          Spacer(modifier = Modifier.height(10.dp))
          Text("请求 UA 策略", style = ArchiveType.indexMeta, color = colors.inkMuted)
          Spacer(modifier = Modifier.height(6.dp))
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            listOf(
              "" to "自动智能",
              "okhttp/5.3.2" to "okhttp/5.3.2",
              "okhttp/3.15" to "okhttp/3.15",
            ).forEach { (uaVal, label) ->
              val active = customVideoUserAgent == uaVal
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(7.dp))
                  .background(if (active) colors.primaryButtonBg else colors.surfaceSubtle)
                  .border(0.7.dp, if (active) colors.primaryButtonBg else colors.hairline, RoundedCornerShape(7.dp))
                  .clickable { onSetCustomVideoUserAgent(uaVal) }
                  .padding(horizontal = 9.dp, vertical = 5.dp),
              ) {
                Text(
                  text = label,
                  style = ArchiveType.indexMeta,
                  color = if (active) colors.primaryButtonFg else colors.inkSecondary,
                  softWrap = false,
                )
              }
            }
          }
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            val u = configUrlInput.trim()
            if (u.isNotEmpty()) {
              showQuickConfigDialog = false
              onQuickImportUrl(u)
            }
          },
        ) {
          Text("导入并切换", color = colors.inkPrimary, fontWeight = FontWeight.SemiBold)
        }
      },
      dismissButton = {
        TextButton(onClick = { showQuickConfigDialog = false }) {
          Text("取消", color = colors.inkMuted)
        }
      },
    )
  }

  // ===== TVBox 交互式配置弹窗（网盘选择 / Cookie 表单 / 扫码图片 / 网页验证） =====
  state.activeActionDialog?.let { dlg ->
    TvBoxActionInteractiveDialog(
      dialog = dlg,
      onSubmitJson = onSubmitActionDialog,
      onOpenWebUrl = onOpenActionWebUrl,
      onDismiss = onDismissActionDialog,
    )
  }
}

@Composable
private fun CategoryPill(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(999.dp))
      .background(if (selected) colors.primaryButtonBg else colors.surface)
      .border(0.75.dp, if (selected) colors.primaryButtonBg else colors.hairline, RoundedCornerShape(999.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 13.dp, vertical = 6.dp),
  ) {
    Text(
      text = label,
      style = ArchiveType.caption,
      fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
      color = if (selected) colors.primaryButtonFg else colors.inkSecondary,
      maxLines = 1,
      softWrap = false,
    )
  }
}

/**
 * 3 列紧凑 2:3 电影海报卡（对标 OK影视 / FongMi 手机端海报墙：左上角年份角标 + 底部半透更新状态/4K画质角标 + 单行清爽标题）
 */
@Composable
private fun PosterWallCard3Col(
  item: VideoItem,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(9.dp))
      .clickable(onClick = onClick),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(0.68f)
        .clip(RoundedCornerShape(9.dp))
        .background(colors.surfaceRaised)
        .border(0.6.dp, colors.hairline, RoundedCornerShape(9.dp)),
    ) {
      VideoPosterImage(
        item = item,
        preferHero = false,
        modifier = Modifier.fillMaxSize(),
      )
      // 左上角年份 / 语种极简角标
      val topTag = item.year.takeIf { it.isNotBlank() } ?: item.lang.takeIf { it.isNotBlank() && it != "多语" }
      if (!topTag.isNullOrBlank()) {
        Box(
          modifier = Modifier
            .align(Alignment.TopStart)
            .padding(5.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(Color(0xB8141413))
            .padding(horizontal = 5.dp, vertical = 2.dp),
        ) {
          Text(
            text = topTag.take(6),
            style = ArchiveType.indexMeta,
            fontSize = 9.sp,
            color = Color(0xFFF5F4EF),
            maxLines = 1,
          )
        }
      }
      // 底部渐变遮罩 + 更新集数 / 4K 画质角标
      val bottomRemark = item.qualityHint.ifBlank { item.status }.ifBlank { item.durationHint }
      if (bottomRemark.isNotBlank()) {
        Box(
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .background(
              Brush.verticalGradient(
                listOf(Color.Transparent, Color(0xCC111110)),
              ),
            )
            .padding(horizontal = 6.dp, vertical = 5.dp),
        ) {
          Text(
            text = bottomRemark,
            style = ArchiveType.indexMeta,
            fontSize = 9.5.sp,
            color = Color(0xFFF3F2EC),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
    Spacer(modifier = Modifier.height(5.dp))
    Text(
      text = item.title,
      style = ArchiveType.caption,
      fontWeight = FontWeight.Medium,
      color = colors.inkPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(horizontal = 1.dp),
    )
  }
}

@Composable
private fun CompactContinueCard(
  item: VideoItem,
  onClick: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  Row(
    modifier = Modifier
      .width(208.dp)
      .clip(RoundedCornerShape(9.dp))
      .background(colors.surface)
      .border(0.7.dp, colors.hairline, RoundedCornerShape(9.dp))
      .clickable(onClick = onClick)
      .padding(7.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier
        .width(42.dp)
        .height(56.dp)
        .clip(RoundedCornerShape(6.dp))
        .background(colors.surfaceRaised),
    ) {
      VideoPosterImage(item = item, modifier = Modifier.fillMaxSize())
    }
    Spacer(modifier = Modifier.width(8.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = item.title,
        style = ArchiveType.caption,
        fontWeight = FontWeight.Medium,
        color = colors.inkPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(modifier = Modifier.height(2.dp))
      val epHint = item.lastEpisodeTitle.ifBlank { "第 ${item.lastEpisodeIndex + 1} 集" }
      val posHint = if (item.lastPositionMs > 0L) " · ${formatVideoDuration(item.lastPositionMs)}" else ""
      Text(
        text = "$epHint$posHint",
        style = ArchiveType.indexMeta,
        color = colors.inkMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(modifier = Modifier.height(5.dp))
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(2.5.dp)
          .clip(CircleShape)
          .background(colors.hairline),
      ) {
        Box(
          modifier = Modifier
            .fillMaxWidth(item.progressFraction.coerceIn(0.06f, 1f))
            .fillMaxHeight()
            .background(colors.inkPrimary),
        )
      }
    }
  }
}

@Composable
private fun EmptyCinemaCard(
  title: String,
  hint: String,
  actionLabel: String,
  onAction: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 18.dp)
      .clip(RoundedCornerShape(ArchiveRadius.card))
      .background(colors.surface)
      .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
      .padding(20.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(title, style = ArchiveType.cardTitle, color = colors.inkPrimary)
    Spacer(modifier = Modifier.height(6.dp))
    Text(hint, style = ArchiveType.caption, color = colors.inkMuted)
    Spacer(modifier = Modifier.height(14.dp))
    Box(
      modifier = Modifier
        .clip(RoundedCornerShape(8.dp))
        .background(colors.primaryButtonBg)
        .clickable(onClick = onAction)
        .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
      Text(actionLabel, style = ArchiveType.caption, color = colors.primaryButtonFg)
    }
  }
}

/**
 * 圆形配置项卡片（对齐 OK影视 `VodOvalHolder`，用于「我的云盘｜我配置」「配置｜中心」等交互站点）
 */
@Composable
private fun OvalActionGridCard(
  item: VideoItem,
  paletteIndex: Int,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  val badgeTones = remember {
    listOf(
      Color(0xFF2B6F77), // 黛青
      Color(0xFF3E6B5C), // 苍松
      Color(0xFF4F6272), // 烟蓝
      Color(0xFF8C6A3A), // 暖琥珀
      Color(0xFF6B5368), // 灰梅
      Color(0xFF4A6B4D), // 竹青
    )
  }
  val tone = badgeTones[paletteIndex % badgeTones.size]
  val glyph = item.title.trim().firstOrNull { !it.isWhitespace() }?.toString() ?: "配"

  Column(
    modifier = modifier
      .clip(RoundedCornerShape(14.dp))
      .background(colors.surface.copy(alpha = 0.72f))
      .border(0.7.dp, colors.hairline, RoundedCornerShape(14.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 8.dp, vertical = 14.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Box(
      modifier = Modifier
        .size(66.dp)
        .clip(CircleShape)
        .background(tone.copy(alpha = if (colors.isDark) 0.32f else 0.14f))
        .border(1.dp, tone.copy(alpha = if (colors.isDark) 0.55f else 0.35f), CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      if (!item.posterUrl.isNullOrBlank()) {
        AsyncImage(
          model = ImageRequest.Builder(LocalContext.current)
            .data(item.posterUrl)
            .crossfade(true)
            .build(),
          contentDescription = item.title,
          contentScale = ContentScale.Crop,
          modifier = Modifier
            .fillMaxSize()
            .clip(CircleShape),
        )
      } else {
        Text(
          text = glyph,
          fontSize = 24.sp,
          fontWeight = FontWeight.Medium,
          color = if (colors.isDark) Color(0xFFF2F1EB) else tone,
        )
      }
    }
    Spacer(modifier = Modifier.height(9.dp))
    Text(
      text = item.title,
      style = ArchiveType.caption,
      fontWeight = FontWeight.Medium,
      color = colors.inkPrimary,
      textAlign = TextAlign.Center,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
    if (item.qualityHint.isNotBlank() && item.qualityHint != "配置") {
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = item.qualityHint,
        style = ArchiveType.indexMeta,
        fontSize = 10.sp,
        color = colors.inkMuted,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/**
 * 宽幅配置/横图卡片（适配 `style.type == "rect"` 且 `ratio > 1.08f`，如双龙配置中心 1.597 比例）
 */
@Composable
private fun WideRectVideoCard(
  item: VideoItem,
  ratio: Float,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(12.dp))
      .background(colors.surface)
      .border(0.75.dp, colors.hairline, RoundedCornerShape(12.dp))
      .clickable(onClick = onClick),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(ratio)
        .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
        .background(colors.surfaceRaised),
      contentAlignment = Alignment.Center,
    ) {
      if (!item.posterUrl.isNullOrBlank()) {
        VideoPosterImage(item = item, preferHero = true, modifier = Modifier.fillMaxSize())
      } else {
        Text(
          text = item.title.take(6),
          style = ArchiveType.cardTitle,
          color = colors.inkSecondary,
          maxLines = 1,
        )
      }
      if (item.qualityHint.isNotBlank()) {
        Box(
          modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(6.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(Color(0xBA141413))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Text(
            text = item.qualityHint,
            style = ArchiveType.indexMeta,
            fontSize = 9.5.sp,
            color = Color(0xFFF5F4EF),
            maxLines = 1,
          )
        }
      }
    }
    Text(
      text = item.title,
      style = ArchiveType.caption,
      fontWeight = FontWeight.Medium,
      color = colors.inkPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
    )
  }
}

/**
 * TVBox `Spider.action(...)` 原生交互对话框：
 * 完整支持网盘选项菜单 (`menu`)、单项/多项输入框 (`input` / `edit` / `multiInput`)、扫码图片 (`imageUrl`) 与网页授权 (`webview`)。
 */
@Composable
private fun TvBoxActionInteractiveDialog(
  dialog: TvBoxActionDialogState,
  onSubmitJson: (String) -> Unit,
  onOpenWebUrl: (url: String, title: String) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  @Suppress("DEPRECATION")
  val clipboard = LocalClipboardManager.current
  var singleValue by remember(dialog) { mutableStateOf(dialog.value) }
  var multiValues by remember(dialog) {
    mutableStateOf(dialog.inputs.associate { it.id to it.value })
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.surface,
    titleContentColor = colors.inkPrimary,
    textContentColor = colors.inkSecondary,
    title = {
      Column {
        Text(
          text = dialog.title.ifBlank { dialog.sourceName },
          style = ArchiveType.sectionTitle,
          color = colors.inkPrimary,
        )
        if (dialog.msg.isNotBlank()) {
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = dialog.msg,
            style = ArchiveType.caption,
            color = colors.inkSecondary,
          )
        }
      }
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 420.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (dialog.imageUrl.isNotBlank()) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(10.dp))
              .background(Color.White)
              .padding(12.dp),
            contentAlignment = Alignment.Center,
          ) {
            AsyncImage(
              model = ImageRequest.Builder(LocalContext.current)
                .data(dialog.imageUrl)
                .crossfade(true)
                .build(),
              contentDescription = "配置二维码",
              contentScale = ContentScale.Fit,
              modifier = Modifier.size(188.dp),
            )
          }
        }

        if (dialog.qrcodeText.isNotBlank()) {
          val ctx = LocalContext.current
          val qrBitmap = remember(dialog.qrcodeText) {
            if (dialog.imageUrl.isBlank()) generateQrCodeBitmap(dialog.qrcodeText, 440) else null
          }
          if (qrBitmap != null) {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White)
                .padding(12.dp),
              contentAlignment = Alignment.Center,
            ) {
              androidx.compose.foundation.Image(
                bitmap = qrBitmap.asImageBitmap(),
                contentDescription = "网盘扫码登录二维码",
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(196.dp),
              )
            }
          }
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(8.dp))
              .background(colors.surfaceSubtle)
              .border(0.7.dp, colors.hairline, RoundedCornerShape(8.dp))
              .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = dialog.qrcodeText,
              style = ArchiveType.indexMeta,
              color = colors.inkPrimary,
              maxLines = 3,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            if (dialog.qrcodeText.startsWith("http", true)) {
              Spacer(modifier = Modifier.width(8.dp))
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                  text = "打开应用",
                  style = ArchiveType.indexMeta,
                  color = colors.primaryButtonFg,
                  modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.primaryButtonBg)
                    .clickable {
                      runCatching {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(dialog.qrcodeText)).apply {
                          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        ctx.startActivity(intent)
                      }.onFailure {
                        onOpenWebUrl(dialog.qrcodeText, dialog.title)
                      }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                )
                Text(
                  text = "内置网页",
                  style = ArchiveType.indexMeta,
                  color = colors.inkPrimary,
                  modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.surfaceRaised)
                    .clickable { onOpenWebUrl(dialog.qrcodeText, dialog.title) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                )
              }
            }
          }
        }

        if (dialog.options.isNotEmpty()) {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            dialog.options.forEach { opt ->
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(10.dp))
                  .background(colors.surfaceSubtle)
                  .border(0.75.dp, colors.borderStrong, RoundedCornerShape(10.dp))
                  .clickable { onSubmitJson(opt.action) }
                  .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = opt.name,
                  style = ArchiveType.body,
                  fontWeight = FontWeight.Medium,
                  color = colors.inkPrimary,
                  modifier = Modifier.weight(1f),
                )
                Icon(
                  imageVector = ArchiveIcons.ChevronRight,
                  contentDescription = null,
                  tint = colors.inkMuted,
                  modifier = Modifier.size(16.dp),
                )
              }
            }
          }
        }

        if (dialog.inputs.isNotEmpty()) {
          dialog.inputs.forEach { field ->
            val v = multiValues[field.id].orEmpty()
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(field.name, style = ArchiveType.caption, fontWeight = FontWeight.Medium, color = colors.inkPrimary)
                Text(
                  text = "粘贴",
                  style = ArchiveType.indexMeta,
                  color = colors.inkMuted,
                  modifier = Modifier.clickable {
                    val clip = clipboard.getText()?.text?.trim().orEmpty()
                    if (clip.isNotEmpty()) multiValues = multiValues + (field.id to clip)
                  },
                )
              }
              OutlinedTextField(
                value = v,
                onValueChange = { multiValues = multiValues + (field.id to it) },
                placeholder = {
                  if (field.tip.isNotBlank()) {
                    Text(field.tip, style = ArchiveType.caption, color = colors.inkMuted)
                  }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
            }
          }
        } else if (dialog.type in setOf("input", "edit")) {
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
              value = singleValue,
              onValueChange = { singleValue = it },
              placeholder = {
                Text(
                  text = dialog.tip.ifBlank { "请输入配置值 / Cookie / Token" },
                  style = ArchiveType.caption,
                  color = colors.inkMuted,
                )
              },
              modifier = Modifier.fillMaxWidth(),
            )
            Text(
              text = "从剪贴板粘贴",
              style = ArchiveType.indexMeta,
              color = colors.inkSecondary,
              modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceRaised)
                .clickable {
                  val clip = clipboard.getText()?.text?.trim().orEmpty()
                  if (clip.isNotEmpty()) singleValue = clip
                }
                .padding(horizontal = 9.dp, vertical = 4.dp),
            )
          }
        }

        if (dialog.webUrl.startsWith("http", ignoreCase = true)) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(10.dp))
              .background(colors.primaryButtonBg)
              .clickable {
                onDismiss()
                onOpenWebUrl(dialog.webUrl, dialog.title)
              }
              .padding(vertical = 11.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text("在内置浏览器中打开配置页", style = ArchiveType.caption, color = colors.primaryButtonFg)
          }
        }
      }
    },
    confirmButton = {
      val needsSubmit = dialog.inputs.isNotEmpty() || dialog.type in setOf("input", "edit")
      if (needsSubmit) {
        TextButton(
          onClick = {
            val payload = buildJsonObject {
              if (dialog.actionId.isNotBlank()) put("actionId", JsonPrimitive(dialog.actionId))
              if (dialog.inputs.isNotEmpty()) {
                multiValues.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
              } else {
                put("value", JsonPrimitive(singleValue.trim()))
              }
            }.toString()
            onSubmitJson(payload)
          },
        ) {
          Text("确认提交", color = colors.inkPrimary, fontWeight = FontWeight.SemiBold)
        }
      } else if (dialog.options.isEmpty()) {
        TextButton(onClick = onDismiss) {
          Text("知道了", color = colors.inkPrimary)
        }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("关闭", color = colors.inkMuted)
      }
    },
  )
}

/** 使用宿主 ZXing 生成高对比度黑白二维码位图，供 TVBox 声明式 `qrcode` 扫码登录直接渲染 */
private fun generateQrCodeBitmap(content: String, sizePx: Int = 440): Bitmap? = runCatching {
  if (content.isBlank()) return null
  val hints = mapOf(
    EncodeHintType.CHARACTER_SET to "UTF-8",
    EncodeHintType.MARGIN to 1,
  )
  val matrix = MultiFormatWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
  val w = matrix.width
  val h = matrix.height
  val pixels = IntArray(w * h)
  for (y in 0 until h) {
    val rowOffset = y * w
    for (x in 0 until w) {
      pixels[rowOffset + x] = if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
  }
  Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
    setPixels(pixels, 0, w, 0, 0, w, h)
  }
}.getOrNull()
