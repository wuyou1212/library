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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sujuan.archive.data.model.VideoRepoRecord
import com.sujuan.archive.data.model.VideoSource
import com.sujuan.archive.data.model.VideoSourceKind
import com.sujuan.archive.data.model.VideoSourcePreferenceItem
import com.sujuan.archive.ui.components.ArchiveGridBackground
import com.sujuan.archive.ui.components.CircleIconAction
import com.sujuan.archive.ui.state.VideoUiState
import com.sujuan.archive.ui.theme.ArchiveIcons
import com.sujuan.archive.ui.theme.ArchiveRadius
import com.sujuan.archive.ui.theme.ArchiveSpacing
import com.sujuan.archive.ui.theme.ArchiveTheme
import com.sujuan.archive.ui.theme.ArchiveType

private enum class VideoSourceFilter(val label: String) {
  ALL("全部"),
  TVBOX("TVBox / 4K"),
  MANGAYOMI("Mangayomi JS"),
  OTHER("CMS · 直播"),
}

/**
 * 影视扩展与仓库管理页：
 * - 支持直接导入 Mangayomi 扩展仓库索引（`anime_index.json`）、单文件 `.js`、苹果 CMS v10 JSON API 与 M3U 片单
 * - GitHub `raw.githubusercontent.com` 自动支持国内镜像回退
 * - 支持一键批量缓存 `.js` 源码、仓库同步更新、NSFW 过滤（默认隐藏）与扩展专属 `SharedPreferences` 可视化配置
 */
@Composable
fun VideoSourceManagerScreen(
  state: VideoUiState,
  showNsfw: Boolean,
  showGrid: Boolean,
  customUserAgent: String = "",
  onSetCustomUserAgent: (String) -> Unit = {},
  onImportUrl: (String) -> Unit,
  onImportRawText: (String) -> Unit,
  onImportLocalFile: () -> Unit,
  onSyncRepo: (VideoRepoRecord) -> Unit,
  onRemoveRepo: (repoUrl: String, deleteExtensions: Boolean) -> Unit,
  onToggleSource: (String) -> Unit,
  onSelectSourceAndBrowse: (String) -> Unit,
  onRefreshSourceCode: (VideoSource) -> Unit,
  onPrefetchAll: () -> Unit,
  onDeleteSource: (String) -> Unit,
  onToggleShowNsfw: () -> Unit,
  onOpenPrefs: (VideoSource) -> Unit,
  onClosePrefs: () -> Unit,
  onSavePref: (sourceId: String, key: String, value: String) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  var urlInput by remember { mutableStateOf("") }
  var filter by remember { mutableStateOf(VideoSourceFilter.ALL) }
  var showPasteDialog by remember { mutableStateOf(false) }
  var pasteText by remember { mutableStateOf("") }

  @Suppress("DEPRECATION")
  val clipboard = LocalClipboardManager.current

  val filteredSources = remember(state.sources, filter, showNsfw) {
    state.sources.filter { src ->
      (showNsfw || !src.isNsfw) && when (filter) {
        VideoSourceFilter.ALL -> true
        VideoSourceFilter.TVBOX -> src.kind == VideoSourceKind.TVBOX_SPIDER || src.kind == VideoSourceKind.TVBOX_T4
        VideoSourceFilter.MANGAYOMI -> src.kind == VideoSourceKind.MANGAYOMI_JS
        VideoSourceFilter.OTHER -> src.kind == VideoSourceKind.MACCMS_JSON || src.kind == VideoSourceKind.M3U_PLAYLIST
      }
    }
  }
  val hiddenNsfwCount = remember(state.sources, showNsfw) {
    if (showNsfw) 0 else state.sources.count { it.isNsfw }
  }

  ArchiveGridBackground(showGrid = showGrid, modifier = modifier) {
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .navigationBarsPadding(),
      contentPadding = PaddingValues(bottom = 40.dp),
    ) {
      item(key = "header") {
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
          Text("影视扩展管理", style = ArchiveType.featuredBookTitle, color = colors.inkPrimary)
          Text(
            text = "${state.sources.count { it.enabled && it.isSupportedRuntime }}/${state.sources.size}",
            style = ArchiveType.tabularCount,
            color = colors.inkMuted,
          )
        }
      }

      // URL 导入卡片
      item(key = "import_box") {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 6.dp)
            .clip(RoundedCornerShape(ArchiveRadius.card))
            .background(colors.surface)
            .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
            .padding(ArchiveSpacing.md),
        ) {
          Text("导入扩展仓库或影视源", style = ArchiveType.cardTitle, color = colors.inkPrimary)
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = "完整支持 TVBox 单仓/多仓（含饭太硬、欧歌/装歌双龙、网盘配置交互、2423 AES 加密、伪装图、中文域名、T4、直播单）、Mangayomi、苹果 CMS 与 M3U。",
            style = ArchiveType.caption,
            color = colors.inkMuted,
          )
          Spacer(modifier = Modifier.height(12.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Box(
              modifier = Modifier
                .weight(1f)
                .height(42.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceSubtle)
                .border(0.75.dp, colors.borderStrong, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp),
              contentAlignment = Alignment.CenterStart,
            ) {
              if (urlInput.isEmpty()) {
                Text(
                  text = "粘贴 anime_index.json / TVBox / CMS / M3U 链接",
                  style = ArchiveType.caption,
                  color = colors.inkMuted,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              BasicTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                singleLine = true,
                textStyle = ArchiveType.caption.copy(color = colors.inkPrimary),
                cursorBrush = SolidColor(colors.inkPrimary),
                modifier = Modifier.fillMaxWidth(),
              )
            }
            Box(
              modifier = Modifier
                .height(42.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.primaryButtonBg)
                .clickable(enabled = !state.isImporting) {
                  val target = urlInput.trim()
                  if (target.isNotEmpty()) {
                    onImportUrl(target)
                    urlInput = ""
                  }
                }
                .padding(horizontal = 14.dp),
              contentAlignment = Alignment.Center,
            ) {
              if (state.isImporting) {
                CircularProgressIndicator(
                  color = colors.primaryButtonFg,
                  strokeWidth = 1.6.dp,
                  modifier = Modifier.size(16.dp),
                )
              } else {
                Text("导入", style = ArchiveType.control, color = colors.primaryButtonFg)
              }
            }
          }
          Spacer(modifier = Modifier.height(10.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            ActionPill(
              label = "剪贴板",
              onClick = {
                val clip = clipboard.getText()?.text?.trim().orEmpty()
                if (clip.startsWith("http")) urlInput = clip
                else if (clip.isNotEmpty()) {
                  pasteText = clip
                  showPasteDialog = true
                }
              },
            )
            ActionPill(
              label = "粘贴源码",
              onClick = { showPasteDialog = true },
            )
            ActionPill(
              label = "本地文件",
              onClick = onImportLocalFile,
            )
          }
          Spacer(modifier = Modifier.height(10.dp))
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("请求 UA：", style = ArchiveType.indexMeta, color = colors.inkMuted)
            listOf(
              "" to "自动智能",
              "okhttp/5.3.2" to "okhttp/5.3.2",
              "okhttp/3.15" to "okhttp/3.15",
            ).forEach { (uaVal, label) ->
              ActionPill(
                label = label,
                active = customUserAgent == uaVal,
                onClick = { onSetCustomUserAgent(uaVal) },
              )
            }
          }
        }
      }

      // 已添加的 Mangayomi 仓库列表
      if (state.repos.isNotEmpty()) {
        item(key = "repos_title") {
          Spacer(modifier = Modifier.height(ArchiveSpacing.lg))
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("已订阅仓库", style = ArchiveType.sectionTitle, color = colors.inkPrimary)
            Text("${state.repos.size} 个", style = ArchiveType.tabularCount, color = colors.inkMuted)
          }
          Spacer(modifier = Modifier.height(8.dp))
        }
        items(items = state.repos, key = { "repo:${it.url}" }) { repo ->
          val isSyncing = state.syncingRepoUrl == repo.url
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp)
              .clip(RoundedCornerShape(ArchiveRadius.card))
              .background(colors.surface)
              .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
              .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(repo.name, style = ArchiveType.cardTitle, color = colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Spacer(modifier = Modifier.height(2.dp))
              Text(
                text = "共 ${repo.totalCount} 项 · ${repo.supportedJsCount} 个可用",
                style = ArchiveType.indexMeta,
                color = colors.inkMuted,
              )
              Text(
                text = repo.url,
                style = ArchiveType.indexMeta,
                color = colors.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Spacer(modifier = Modifier.width(8.dp))
            ActionPill(
              label = if (isSyncing) "同步中…" else "同步",
              onClick = { if (!isSyncing) onSyncRepo(repo) },
            )
            Spacer(modifier = Modifier.width(6.dp))
            Box(
              modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable { onRemoveRepo(repo.url, true) },
              contentAlignment = Alignment.Center,
            ) {
              Icon(ArchiveIcons.Trash, contentDescription = "移除仓库与扩展", tint = colors.inkMuted, modifier = Modifier.size(15.dp))
            }
          }
        }
      }

      // 扩展筛选与工具行
      item(key = "ext_toolbar") {
        Spacer(modifier = Modifier.height(ArchiveSpacing.lg))
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ArchiveSpacing.pageHorizontal),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("已安装扩展", style = ArchiveType.sectionTitle, color = colors.inkPrimary)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            val pfLabel = if (state.isPrefetchingAll) {
              "缓存 ${state.prefetchProgress.first}/${state.prefetchProgress.second}"
            } else "缓存全部 JS"
            ActionPill(label = pfLabel, onClick = onPrefetchAll)
            ActionPill(
              label = if (showNsfw) "NSFW 开" else "NSFW 关",
              active = showNsfw,
              onClick = onToggleShowNsfw,
            )
          }
        }
        if (hiddenNsfwCount > 0) {
          Text(
            text = "已默认隐藏 $hiddenNsfwCount 个标记为 NSFW 的扩展，可在右上切换显示",
            style = ArchiveType.indexMeta,
            color = colors.inkMuted,
            modifier = Modifier.padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp),
          )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = ArchiveSpacing.pageHorizontal),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          VideoSourceFilter.entries.forEach { f ->
            ActionPill(label = f.label, active = filter == f, onClick = { filter = f })
          }
        }
        Spacer(modifier = Modifier.height(10.dp))
      }

      items(items = filteredSources, key = { it.id }) { src ->
        VideoSourceRowCard(
          source = src,
          onToggle = { onToggleSource(src.id) },
          onBrowse = { onSelectSourceAndBrowse(src.id) },
          onRefreshCode = { onRefreshSourceCode(src) },
          onOpenPrefs = { onOpenPrefs(src) },
          onDelete = { onDeleteSource(src.id) },
          modifier = Modifier.padding(horizontal = ArchiveSpacing.pageHorizontal, vertical = 4.dp),
        )
      }
    }
  }

  if (showPasteDialog) {
    AlertDialog(
      onDismissRequest = { showPasteDialog = false },
      containerColor = colors.surface,
      title = { Text("粘贴影视扩展内容", style = ArchiveType.featuredBookTitle, color = colors.inkPrimary) },
      text = {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceSubtle)
            .border(0.75.dp, colors.borderStrong, RoundedCornerShape(8.dp))
            .padding(10.dp),
        ) {
          if (pasteText.isEmpty()) {
            Text(
              text = "支持粘贴 Mangayomi anime_index.json、单文件 .js 源码或 #EXTM3U 片单内容",
              style = ArchiveType.caption,
              color = colors.inkMuted,
            )
          }
          BasicTextField(
            value = pasteText,
            onValueChange = { pasteText = it },
            textStyle = ArchiveType.indexMeta.copy(color = colors.inkPrimary),
            cursorBrush = SolidColor(colors.inkPrimary),
            modifier = Modifier
              .fillMaxSize()
              .verticalScroll(rememberScrollState()),
          )
        }
      },
      confirmButton = {
        TextButton(onClick = {
          val raw = pasteText.trim()
          if (raw.isNotEmpty()) onImportRawText(raw)
          pasteText = ""
          showPasteDialog = false
        }) { Text("导入", color = colors.inkPrimary) }
      },
      dismissButton = {
        TextButton(onClick = { showPasteDialog = false }) { Text("取消", color = colors.inkMuted) }
      },
    )
  }

  // Mangayomi 扩展专属偏好配置弹窗（SharedPreferences）
  val prefSrc = state.editingPrefsSource
  if (prefSrc != null) {
    VideoSourcePrefsDialog(
      source = prefSrc,
      schema = state.editingPrefsSchema,
      isLoading = state.isLoadingPrefs,
      onSave = { k, v -> onSavePref(prefSrc.id, k, v) },
      onDismiss = onClosePrefs,
    )
  }
}

@Composable
private fun VideoSourceRowCard(
  source: VideoSource,
  onToggle: () -> Unit,
  onBrowse: () -> Unit,
  onRefreshCode: () -> Unit,
  onOpenPrefs: () -> Unit,
  onDelete: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = ArchiveTheme.colors
  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(ArchiveRadius.card))
      .background(colors.surface)
      .border(0.75.dp, colors.hairline, RoundedCornerShape(ArchiveRadius.card))
      .clickable(enabled = source.isSupportedRuntime, onClick = onBrowse)
      .padding(horizontal = 14.dp, vertical = 12.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = source.name,
            style = ArchiveType.cardTitle,
            fontWeight = FontWeight.Medium,
            color = if (source.isSupportedRuntime) colors.inkPrimary else colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          val badge = if (source.kind == VideoSourceKind.MANGAYOMI_JS && !source.isSupportedRuntime) {
            "Dart 暂不支持"
          } else source.kind.badge
          Text(
            text = badge,
            style = ArchiveType.indexMeta,
            color = if (source.isSupportedRuntime) colors.inkSecondary else colors.statusWarn,
            modifier = Modifier
              .clip(RoundedCornerShape(4.dp))
              .background(colors.surfaceSubtle)
              .border(0.6.dp, colors.hairline, RoundedCornerShape(4.dp))
              .padding(horizontal = 5.dp, vertical = 1.dp),
          )
          if (source.isNsfw) {
            Text(
              text = "18+",
              style = ArchiveType.indexMeta,
              color = colors.statusError,
            )
          }
        }
        Spacer(modifier = Modifier.height(3.dp))
        val cacheHint = when {
          source.kind != VideoSourceKind.MANGAYOMI_JS -> source.kind.label
          !source.isSupportedRuntime -> "需要 Dart 引擎"
          source.hasCachedCode -> "v${source.version} · 已缓存源码"
          else -> "v${source.version} · 首次浏览自动下载"
        }
        Text(
          text = "${source.displayLang} · $cacheHint",
          style = ArchiveType.indexMeta,
          color = colors.inkMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Switch(
        checked = source.enabled && source.isSupportedRuntime,
        enabled = source.isSupportedRuntime,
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

    Spacer(modifier = Modifier.height(8.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (source.isSupportedRuntime) {
        ActionPill(label = "浏览片库", onClick = onBrowse)
      }
      if (source.kind == VideoSourceKind.MANGAYOMI_JS && source.isSupportedRuntime) {
        ActionPill(label = "偏好设置", onClick = onOpenPrefs)
        if (!source.sourceCodeUrl.isNullOrBlank()) {
          ActionPill(label = if (source.hasCachedCode) "更新 JS" else "下载 JS", onClick = onRefreshCode)
        }
      }
      Spacer(modifier = Modifier.weight(1f))
      Text(
        text = "删除",
        style = ArchiveType.indexMeta,
        color = colors.statusError,
        modifier = Modifier
          .clickable(onClick = onDelete)
          .padding(horizontal = 4.dp, vertical = 4.dp),
      )
    }
  }
}

@Composable
private fun ActionPill(
  label: String,
  active: Boolean = false,
  onClick: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(6.dp))
      .background(if (active) colors.primaryButtonBg else colors.surfaceSubtle)
      .border(0.7.dp, if (active) colors.primaryButtonBg else colors.hairline, RoundedCornerShape(6.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 9.dp, vertical = 5.dp),
  ) {
    Text(
      text = label,
      style = ArchiveType.indexMeta,
      color = if (active) colors.primaryButtonFg else colors.inkPrimary,
      maxLines = 1,
    )
  }
}

@Composable
private fun VideoSourcePrefsDialog(
  source: VideoSource,
  schema: List<VideoSourcePreferenceItem>,
  isLoading: Boolean,
  onSave: (key: String, value: String) -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = ArchiveTheme.colors
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.surface,
    title = { Text("${source.name} · 扩展偏好", style = ArchiveType.featuredBookTitle, color = colors.inkPrimary) },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 360.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        when {
          isLoading -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
              CircularProgressIndicator(color = colors.inkPrimary, strokeWidth = 1.6.dp, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(8.dp))
              Text("正在读取扩展配置项…", style = ArchiveType.caption, color = colors.inkMuted)
            }
          }
          schema.isEmpty() -> {
            Text("该扩展未声明额外可配置项。", style = ArchiveType.body, color = colors.inkSecondary)
          }
          else -> {
            schema.forEach { pref ->
              val currentVal = source.preferences[pref.key] ?: pref.defaultValue
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(pref.title, style = ArchiveType.cardTitle, color = colors.inkPrimary)
                if (pref.summary.isNotBlank()) {
                  Text(pref.summary, style = ArchiveType.indexMeta, color = colors.inkMuted)
                }
                when (pref.type) {
                  "switch" -> {
                    val checked = currentVal.equals("true", ignoreCase = true)
                    Switch(
                      checked = checked,
                      onCheckedChange = { onSave(pref.key, it.toString()) },
                    )
                  }
                  "list" -> {
                    Row(
                      modifier = Modifier.horizontalScroll(rememberScrollState()),
                      horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                      pref.entries.forEachIndexed { idx, label ->
                        val v = pref.entryValues.getOrNull(idx) ?: label
                        ActionPill(label = label, active = currentVal == v, onClick = { onSave(pref.key, v) })
                      }
                    }
                  }
                  else -> {
                    var draft by remember(pref.key, currentVal) { mutableStateOf(currentVal) }
                    Row(
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                      Box(
                        modifier = Modifier
                          .weight(1f)
                          .clip(RoundedCornerShape(6.dp))
                          .background(colors.surfaceSubtle)
                          .border(0.7.dp, colors.borderStrong, RoundedCornerShape(6.dp))
                          .padding(horizontal = 8.dp, vertical = 7.dp),
                      ) {
                        BasicTextField(
                          value = draft,
                          onValueChange = { draft = it },
                          singleLine = true,
                          textStyle = ArchiveType.caption.copy(color = colors.inkPrimary),
                          cursorBrush = SolidColor(colors.inkPrimary),
                          modifier = Modifier.fillMaxWidth(),
                        )
                      }
                      ActionPill(label = "保存", onClick = { onSave(pref.key, draft.trim()) })
                    }
                  }
                }
              }
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) { Text("完成", color = colors.inkPrimary) }
    },
  )
}
